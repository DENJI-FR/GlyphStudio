package com.glyphstudio.app.toys

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.VibrationEffect
import android.os.VibratorManager
import com.glyphstudio.app.data.GlyphToyType
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Interactive mini-app engine for the 7 rear-Glyph toys on Nothing Phone (3a) / (3a) Pro.
 *
 * Battery & Sensor Hygiene:
 * - Registers [Sensor.TYPE_ACCELEROMETER] ONLY while a sensor-driven toy is actively running.
 * - Registers the charging BroadcastReceiver ONLY while [GlyphToyType.GLYPH_PET] is actively running.
 * - Immediately unregisters everything, cancels jobs, and turns off LEDs on [stop].
 */
class GlyphToysEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val rotationVectorSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val magnetometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val vibrator = runCatching {
        (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    }.getOrNull()

    private var sensorRegistered = false
    private var compassRegistered = false
    private var batteryReceiverRegistered = false
    private var activeJob: Job? = null
    private var actionJob: Job? = null

    private val _activeToy = MutableStateFlow<GlyphToyType?>(null)
    val activeToy: StateFlow<GlyphToyType?> = _activeToy.asStateFlow()

    private val _statusText = MutableStateFlow("Ready")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _headlineValue = MutableStateFlow("")
    val headlineValue: StateFlow<String> = _headlineValue.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    // Spirit Level live readout
    private val _levelAngleDeg = MutableStateFlow(0f)
    val levelAngleDeg: StateFlow<Float> = _levelAngleDeg.asStateFlow()

    private val _isLevelLocked = MutableStateFlow(false)
    val isLevelLocked: StateFlow<Boolean> = _isLevelLocked.asStateFlow()

    // Tug-of-War state (0 = P2 wins, 36 = P1 wins, 18 = center)
    private val _tugFrontier = MutableStateFlow(18)
    val tugFrontier: StateFlow<Int> = _tugFrontier.asStateFlow()

    private val _tugWinner = MutableStateFlow<Int?>(null)
    val tugWinner: StateFlow<Int?> = _tugWinner.asStateFlow()

    // Stopwatch state
    private val _stopwatchRunning = MutableStateFlow(false)
    val stopwatchRunning: StateFlow<Boolean> = _stopwatchRunning.asStateFlow()
    private var stopwatchAccumulatedMs = 0L
    private var stopwatchStartedAtMs = 0L

    // Compass state
    @Volatile
    private var compassHeadingDeg = 0f
    private var smoothedCompassDeg = 0f
    private var wasFacingNorth = false
    private val magValues = FloatArray(3)
    private val accelValuesForCompass = FloatArray(3)
    private var hasMagSample = false
    private var hasAccelSampleForCompass = false
    private val rotMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    // Pet / Battery charging state
    private var petCharging = false
    private var petDizzyUntilMs = 0L

    // Lie Detector rigged outcome (null = random, true = TRUTH, false = LIE)
    private var lieRiggedOutcome: Boolean? = null

    // Air-Drum linear high-pass filter & decay envelopes
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = SensorManager.GRAVITY_EARTH
    private var lastKickMs = 0L
    private var lastSnareMs = 0L
    private var lastHatMs = 0L
    private var kickEnv = 0f
    private var snareEnv = 0f
    private var hatEnv = 0f

    // Shake detection & level filter state
    private var lastShakeMs = 0L
    private var smoothedAccelMag = SensorManager.GRAVITY_EARTH
    private var smoothedLevelDeg = 0f
    private var wasLevelLocked = false

    val hasAccelerometer: Boolean
        get() = accelerometer != null

    val hasCompassSensor: Boolean
        get() = rotationVectorSensor != null || (accelerometer != null && magnetometer != null)

    // Ordered clockwise A + C ring indices for Spin the Bottle, Compass & Stopwatch (31 segments)
    private val spinRing = IntArray(GlyphMapping.C_RANGE.count() + GlyphMapping.A_RANGE.count()) { i ->
        if (i < GlyphMapping.C_RANGE.count()) GlyphMapping.C_RANGE.first + i
        else GlyphMapping.A_RANGE.first + (i - GlyphMapping.C_RANGE.count())
    }

    private val chargingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            petCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
    }

    fun start(toy: GlyphToyType) {
        stop(clearHardware = false)
        _activeToy.value = toy
        _isBusy.value = false
        wasLevelLocked = false
        _isLevelLocked.value = false

        if (toy.usesSensor && toy != GlyphToyType.COMPASS) {
            registerAccelerometer()
        }

        when (toy) {
            GlyphToyType.MAGIC_8_BALL -> {
                _headlineValue.value = "?"
                _statusText.value = "Shake phone or tap Shake"
                startOracleIdleLoop()
            }

            GlyphToyType.SPIN_ROULETTE -> {
                _headlineValue.value = "—"
                _statusText.value = "Tap or shake to spin A + C"
                glyphController.setChannels(previewFrame(toy))
            }

            GlyphToyType.POCKET_DICE -> {
                _headlineValue.value = "—"
                _statusText.value = "Shake to roll d6"
                glyphController.setChannels(previewFrame(toy))
            }

            GlyphToyType.SPIRIT_LEVEL -> {
                _headlineValue.value = "0.0°"
                _statusText.value = if (hasAccelerometer) "Balance along Arc C" else "No accelerometer"
                startSpiritLevelLoop()
            }

            GlyphToyType.TUG_OF_WAR -> {
                _tugFrontier.value = 18
                _tugWinner.value = null
                _headlineValue.value = "18 · 18"
                _statusText.value = "Tap battle — push to opponent"
                renderTugFrame(18, pulse = false)
            }

            GlyphToyType.DAYLIGHT_ARC -> {
                startDaylightArcLoop()
            }

            GlyphToyType.GLYPH_PET -> {
                registerChargingReceiver()
                petCharging = readIsChargingNow()
                petDizzyUntilMs = 0L
                startPetLoop()
            }

            GlyphToyType.LIE_DETECTOR -> {
                lieRiggedOutcome = null
                _headlineValue.value = "READY"
                _statusText.value = "Place finger · tap Test"
                glyphController.setChannels(previewFrame(toy))
            }

            GlyphToyType.AIR_DRUM -> {
                kickEnv = 0f
                snareEnv = 0f
                hatEnv = 0f
                _headlineValue.value = "LIVE"
                _statusText.value = if (hasAccelerometer) "Flick Z=Kick · X=Snare · Y=Hat" else "Tap pads below"
                startAirDrumLoop()
            }

            GlyphToyType.GLYPH_CLOCK -> {
                startClockLoop()
            }

            GlyphToyType.RPS_GAME -> {
                _headlineValue.value = "RPS"
                _statusText.value = "Shake or tap Play"
                glyphController.setChannels(previewFrame(toy))
            }

            GlyphToyType.COMPASS -> {
                wasFacingNorth = false
                hasMagSample = false
                hasAccelSampleForCompass = false
                registerCompassSensors()
                _headlineValue.value = "0° N"
                _statusText.value = if (hasCompassSensor) "Rotate to align North" else "No compass sensor"
                startCompassLoop()
            }

            GlyphToyType.STOPWATCH -> {
                stopwatchAccumulatedMs = 0L
                stopwatchStartedAtMs = 0L
                _stopwatchRunning.value = false
                _headlineValue.value = "00:00.0"
                _statusText.value = "Tap Start / Pause"
                startStopwatchLoop()
            }

            GlyphToyType.BATTERY_ORB -> {
                registerChargingReceiver()
                petCharging = readIsChargingNow()
                startBatteryOrbLoop()
            }
        }
    }

    /**
     * Triggers the toy's primary manual action (Shake / Spin / Roll / Rematch / Refresh / Test / Kick / Play / Start-Pause).
     */
    fun triggerAction() {
        when (_activeToy.value) {
            GlyphToyType.MAGIC_8_BALL -> triggerEightBall()
            GlyphToyType.SPIN_ROULETTE -> triggerSpin()
            GlyphToyType.POCKET_DICE -> triggerDiceRoll()
            GlyphToyType.TUG_OF_WAR -> resetTugOfWar()
            GlyphToyType.DAYLIGHT_ARC -> renderDaylightNow()
            GlyphToyType.GLYPH_PET -> triggerPetDizzy()
            GlyphToyType.LIE_DETECTOR -> triggerLieDetector()
            GlyphToyType.AIR_DRUM -> triggerDrumHit(DrumPad.KICK)
            GlyphToyType.GLYPH_CLOCK -> renderClockNow()
            GlyphToyType.RPS_GAME -> triggerRps()
            GlyphToyType.STOPWATCH -> toggleStopwatch()
            GlyphToyType.BATTERY_ORB -> renderBatteryOrbNow(0)
            GlyphToyType.SPIRIT_LEVEL, GlyphToyType.COMPASS, null -> Unit
        }
    }

    fun resetStopwatch() {
        if (_activeToy.value != GlyphToyType.STOPWATCH) return
        _stopwatchRunning.value = false
        stopwatchAccumulatedMs = 0L
        stopwatchStartedAtMs = 0L
        _headlineValue.value = "00:00.0"
        _statusText.value = "Reset · tap Start"
        hapticClick()
        glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
    }

    private fun toggleStopwatch() {
        if (_stopwatchRunning.value) {
            stopwatchAccumulatedMs += (System.currentTimeMillis() - stopwatchStartedAtMs).coerceAtLeast(0L)
            _stopwatchRunning.value = false
            _statusText.value = "Paused · tap to resume"
            hapticClick()
        } else {
            stopwatchStartedAtMs = System.currentTimeMillis()
            _stopwatchRunning.value = true
            _statusText.value = "Running · minutes on B"
            hapticHeavy()
        }
    }

    fun setLieDetectorOutcome(isTruth: Boolean) {
        if (_activeToy.value != GlyphToyType.LIE_DETECTOR) return
        lieRiggedOutcome = isTruth
    }

    fun triggerDrumHit(pad: DrumPad) {
        if (_activeToy.value != GlyphToyType.AIR_DRUM) return
        when (pad) {
            DrumPad.KICK -> {
                kickEnv = 1f
                _headlineValue.value = "KICK"
                _statusText.value = "Arc C punch"
                hapticHeavy()
            }

            DrumPad.SNARE -> {
                snareEnv = 1f
                _headlineValue.value = "SNARE"
                _statusText.value = "Arc A crack"
                hapticClick()
            }

            DrumPad.HI_HAT -> {
                hatEnv = 1f
                _headlineValue.value = "HI-HAT"
                _statusText.value = "Strip B shimmer"
                hapticTick()
            }
        }
    }

    fun player1Tap() {
        if (_activeToy.value != GlyphToyType.TUG_OF_WAR || _tugWinner.value != null) return
        val next = (_tugFrontier.value + 1).coerceAtMost(GlyphMapping.CHANNEL_COUNT)
        _tugFrontier.value = next
        _headlineValue.value = "$next · ${GlyphMapping.CHANNEL_COUNT - next}"
        hapticTick()
        if (next >= GlyphMapping.CHANNEL_COUNT) {
            finishTugOfWar(winner = 1)
        } else {
            renderTugFrame(next, pulse = true)
        }
    }

    fun player2Tap() {
        if (_activeToy.value != GlyphToyType.TUG_OF_WAR || _tugWinner.value != null) return
        val next = (_tugFrontier.value - 1).coerceAtLeast(0)
        _tugFrontier.value = next
        _headlineValue.value = "$next · ${GlyphMapping.CHANNEL_COUNT - next}"
        hapticTick()
        if (next <= 0) {
            finishTugOfWar(winner = 2)
        } else {
            renderTugFrame(next, pulse = true)
        }
    }

    fun resetTugOfWar() {
        if (_activeToy.value != GlyphToyType.TUG_OF_WAR) return
        actionJob?.cancel()
        _tugWinner.value = null
        _tugFrontier.value = 18
        _headlineValue.value = "18 · 18"
        _statusText.value = "Tap battle — push to opponent"
        renderTugFrame(18, pulse = false)
    }

    /**
     * Immediately cancels all toy loops, unregisters accelerometer, compass & battery receivers,
     * and optionally turns off all Glyph LEDs.
     */
    fun stop(clearHardware: Boolean = true) {
        activeJob?.cancel()
        activeJob = null
        actionJob?.cancel()
        actionJob = null
        unregisterAccelerometer()
        unregisterCompassSensors()
        unregisterChargingReceiver()
        _activeToy.value = null
        _isBusy.value = false
        _isLevelLocked.value = false
        _stopwatchRunning.value = false
        wasLevelLocked = false
        wasFacingNorth = false
        lieRiggedOutcome = null
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    /**
     * Deterministic static preview pattern shown on inactive carousel cards.
     */
    fun previewFrame(toy: GlyphToyType): FloatArray {
        val out = FloatArray(GlyphMapping.CHANNEL_COUNT)
        when (toy) {
            GlyphToyType.MAGIC_8_BALL -> {
                out[9] = 0.9f; out[10] = 0.9f
                out[25] = 0.45f
                out[33] = 0.35f
            }

            GlyphToyType.SPIN_ROULETTE -> {
                for (k in 0..4) out[spinRing[k]] = 0.2f + k * 0.2f
                out[spinRing[22]] = 0.35f
            }

            GlyphToyType.POCKET_DICE -> {
                diceIndices(5).forEach { out[it] = 0.95f }
            }

            GlyphToyType.SPIRIT_LEVEL -> {
                out[9] = 0.95f; out[10] = 0.95f
                out[8] = 0.3f; out[11] = 0.3f
            }

            GlyphToyType.TUG_OF_WAR -> {
                for (i in 0 until 18) out[i] = if (i == 17) 1f else 0.35f
                out[18] = 0.75f
            }

            GlyphToyType.DAYLIGHT_ARC -> {
                val (sunIdx, _) = computeDaylightPosition()
                val center = (sunIdx ?: 10f)
                for (i in GlyphMapping.C_RANGE) {
                    val d = abs(i - center)
                    out[i] = exp(-(d * d) / 4.2f).coerceIn(0f, 1f)
                }
            }

            GlyphToyType.GLYPH_PET -> {
                for (i in 6..13) out[i] = 0.5f
                out[23] = 0.9f; out[27] = 0.9f
                out[33] = 0.35f
            }

            GlyphToyType.LIE_DETECTOR -> {
                out[9] = 0.75f; out[10] = 0.75f
                out[25] = 0.75f
                out[31] = 0.4f; out[33] = 0.9f; out[35] = 0.4f
            }

            GlyphToyType.AIR_DRUM -> {
                for (i in GlyphMapping.C_RANGE) out[i] = if (i in 5..14) 0.75f else 0.22f
                for (i in GlyphMapping.A_RANGE) out[i] = 0.42f
                for (i in GlyphMapping.B_RANGE) out[i] = 0.6f
            }

            GlyphToyType.GLYPH_CLOCK -> {
                for (i in 0..11) out[i] = 0.45f
                out[11] = 1f
                out[24] = 0.9f; out[25] = 0.5f
                out[33] = 0.75f
            }

            GlyphToyType.RPS_GAME -> {
                for (i in GlyphMapping.B_RANGE) out[i] = 0.85f
                for (i in 4..15) out[i] = 0.35f
                out[21] = 0.9f; out[29] = 0.9f
            }

            GlyphToyType.COMPASS -> {
                out[19] = 1f; out[18] = 0.5f; out[20] = 0.5f
                out[33] = 0.2f
            }

            GlyphToyType.STOPWATCH -> {
                for (i in 0..9) out[i] = 0.2f + (i / 10f) * 0.8f
                out[31] = 0.9f
            }

            GlyphToyType.BATTERY_ORB -> {
                val pct = readBatteryPercentNow()
                val lit = ((pct / 100f) * 20f).toInt().coerceIn(0, 20)
                for (i in 0 until lit) out[i] = 0.85f
                out[33] = 0.6f
            }
        }
        return out
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val toy = _activeToy.value ?: return

        // North Compass heading via Rotation Vector (preferred) or Accel + Magnetometer fallback.
        if (toy == GlyphToyType.COMPASS) {
            when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                    SensorManager.getOrientation(rotMatrix, orientationAngles)
                    val azDeg = ((Math.toDegrees(orientationAngles[0].toDouble()).toFloat()) + 360f) % 360f
                    updateCompassHeading(azDeg)
                }

                Sensor.TYPE_ACCELEROMETER -> {
                    System.arraycopy(event.values, 0, accelValuesForCompass, 0, 3)
                    hasAccelSampleForCompass = true
                    if (hasMagSample && SensorManager.getRotationMatrix(rotMatrix, null, accelValuesForCompass, magValues)) {
                        SensorManager.getOrientation(rotMatrix, orientationAngles)
                        val azDeg = ((Math.toDegrees(orientationAngles[0].toDouble()).toFloat()) + 360f) % 360f
                        updateCompassHeading(azDeg)
                    }
                }

                Sensor.TYPE_MAGNETIC_FIELD -> {
                    System.arraycopy(event.values, 0, magValues, 0, 3)
                    hasMagSample = true
                }
            }
            return
        }

        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val ax = event.values[0]
        val ay = event.values[1]
        val az = event.values[2]

        // Spirit Bubble Level uses continuous lateral tilt mapped onto Arc C (0..19).
        // A physical air bubble floats toward the higher edge (rear-view: -ax points high).
        if (toy == GlyphToyType.SPIRIT_LEVEL) {
            val rawDeg = if (abs(az) > abs(ay)) {
                Math.toDegrees(atan2((-ax).toDouble(), sqrt((ay * ay + az * az).toDouble()))).toFloat()
            } else {
                Math.toDegrees(atan2((-ax).toDouble(), abs(ay).toDouble().coerceAtLeast(0.1))).toFloat()
            }
            smoothedLevelDeg = smoothedLevelDeg * 0.78f + rawDeg.coerceIn(-60f, 60f) * 0.22f
            _levelAngleDeg.value = smoothedLevelDeg
            val locked = abs(smoothedLevelDeg) <= 1.0f
            _isLevelLocked.value = locked
            if (locked && !wasLevelLocked) {
                hapticTick()
            }
            wasLevelLocked = locked
            return
        }

        // Air-Drum linear acceleration flick detector (Kick=Z, Snare=X, Hi-Hat=Y).
        if (toy == GlyphToyType.AIR_DRUM) {
            gravityX = gravityX * 0.82f + ax * 0.18f
            gravityY = gravityY * 0.82f + ay * 0.18f
            gravityZ = gravityZ * 0.82f + az * 0.18f
            val dx = ax - gravityX
            val dy = ay - gravityY
            val dz = az - gravityZ
            val now = System.currentTimeMillis()

            val adx = abs(dx)
            val ady = abs(dy)
            val adz = abs(dz)
            if (adz >= adx && adz >= ady && adz > DRUM_KICK_THRESHOLD && now - lastKickMs > DRUM_COOLDOWN_MS) {
                lastKickMs = now
                triggerDrumHit(DrumPad.KICK)
            } else if (adx >= ady && adx > DRUM_SNARE_THRESHOLD && now - lastSnareMs > DRUM_COOLDOWN_MS) {
                lastSnareMs = now
                triggerDrumHit(DrumPad.SNARE)
            } else if (ady > DRUM_HAT_THRESHOLD && now - lastHatMs > DRUM_COOLDOWN_MS) {
                lastHatMs = now
                triggerDrumHit(DrumPad.HI_HAT)
            }
            return
        }

        // Shake detection using gravity-subtracted acceleration magnitude.
        val mag = hypot(hypot(ax, ay), az)
        smoothedAccelMag = smoothedAccelMag * 0.85f + mag * 0.15f
        val delta = mag - smoothedAccelMag
        val now = System.currentTimeMillis()
        if (delta > SHAKE_THRESHOLD_DELTA && now - lastShakeMs > SHAKE_COOLDOWN_MS) {
            lastShakeMs = now
            when (toy) {
                GlyphToyType.MAGIC_8_BALL -> triggerEightBall()
                GlyphToyType.SPIN_ROULETTE -> triggerSpin()
                GlyphToyType.POCKET_DICE -> triggerDiceRoll()
                GlyphToyType.GLYPH_PET -> triggerPetDizzy()
                GlyphToyType.RPS_GAME -> triggerRps()
                else -> Unit
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ==================== 1. MAGIC 8-BALL ====================

    private fun startOracleIdleLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            var phase = 0f
            while (isActive && _activeToy.value == GlyphToyType.MAGIC_8_BALL) {
                if (!_isBusy.value) {
                    val pulse = 0.22f + 0.55f * ((sin(phase) + 1f) * 0.5f)
                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    frame[9] = pulse; frame[10] = pulse
                    frame[25] = pulse * 0.5f
                    glyphController.setChannels(frame)
                    phase += 0.18f
                }
                delay(45L)
            }
        }
    }

    private fun triggerEightBall() {
        if (_isBusy.value) return
        _isBusy.value = true
        _headlineValue.value = "…"
        _statusText.value = "Reading the arcs…"
        hapticClick()

        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                // Swirling thinking sweep across C -> A -> B
                val n = GlyphMapping.CHANNEL_COUNT
                for (step in 0 until 32) {
                    val frame = FloatArray(n)
                    val head = (step * 2) % n
                    for (t in 0..5) {
                        val idx = (head - t + n) % n
                        frame[idx] = exp(-t * 0.45f)
                    }
                    glyphController.setChannels(frame)
                    delay(38L)
                }

                when (Random.nextInt(3)) {
                    0 -> { // YES: full 36-pixel double pulse
                        val phrase = YES_PHRASES.random()
                        _headlineValue.value = "YES"
                        _statusText.value = phrase
                        repeat(2) {
                            glyphController.setChannels(FloatArray(n) { 1f })
                            hapticClick()
                            delay(170L)
                            glyphController.setChannels(FloatArray(n))
                            delay(110L)
                        }
                        glyphController.setChannels(FloatArray(n) { 0.85f })
                    }

                    1 -> { // NO: sharp double blink on Strip B
                        val phrase = NO_PHRASES.random()
                        _headlineValue.value = "NO"
                        _statusText.value = phrase
                        val bOnly = FloatArray(n)
                        for (i in GlyphMapping.B_RANGE) bOnly[i] = 1f
                        repeat(2) {
                            glyphController.setChannels(bOnly)
                            hapticHeavy()
                            delay(140L)
                            glyphController.setChannels(FloatArray(n))
                            delay(100L)
                        }
                        glyphController.setChannels(bOnly)
                    }

                    else -> { // MAYBE: slow half-wave on Arc C
                        val phrase = MAYBE_PHRASES.random()
                        _headlineValue.value = "MAYBE"
                        _statusText.value = phrase
                        hapticTick()
                        for (p in 0..24) {
                            val frame = FloatArray(n)
                            val center = (p / 24f) * 19f
                            for (i in GlyphMapping.C_RANGE) {
                                val d = abs(i - center)
                                frame[i] = exp(-(d * d) / 7f)
                            }
                            glyphController.setChannels(frame)
                            delay(42L)
                        }
                    }
                }
                delay(1800L)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isBusy.value = false
            }
        }
    }

    // ==================== 2. SPIN THE BOTTLE / ROULETTE ====================

    private fun triggerSpin() {
        if (_isBusy.value) return
        _isBusy.value = true
        _headlineValue.value = "···"
        _statusText.value = "Spinning A + C…"
        hapticClick()

        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                val len = spinRing.size
                var pos = Random.nextFloat() * len
                var speed = Random.nextFloat() * 14f + 22f // segments per second
                var lastSlot = pos.toInt() % len

                while (isActive && speed > 0.55f) {
                    val dt = 0.028f
                    pos = (pos + speed * dt) % len
                    speed *= exp(-1.35f * dt)

                    val slot = pos.toInt().coerceIn(0, len - 1)
                    if (slot != lastSlot && speed < 8f) {
                        hapticTick()
                    }
                    lastSlot = slot

                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    for (t in 0..4) {
                        val s = (slot - t + len) % len
                        frame[spinRing[s]] = exp(-t * 0.55f)
                    }
                    glyphController.setChannels(frame)
                    delay(28L)
                }

                val winnerIdx = spinRing[lastSlot]
                val winnerLabel = GlyphMapping.labelOf(winnerIdx)
                _headlineValue.value = winnerLabel
                _statusText.value = "Winner: $winnerLabel"

                val winFrame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                winFrame[winnerIdx] = 1f
                repeat(3) {
                    glyphController.setChannels(winFrame)
                    hapticClick()
                    delay(170L)
                    glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                    delay(120L)
                }
                glyphController.setChannels(winFrame)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isBusy.value = false
            }
        }
    }

    // ==================== 3. POCKET DICE (d6) ====================

    private fun triggerDiceRoll() {
        if (_isBusy.value) return
        _isBusy.value = true
        _headlineValue.value = "…"
        _statusText.value = "Rolling d6…"
        hapticClick()

        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                // Quick tumbling sparkle across Arc C
                repeat(12) {
                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    val tempRoll = Random.nextInt(1, 7)
                    diceIndices(tempRoll).forEach { frame[it] = 0.8f }
                    glyphController.setChannels(frame)
                    delay(55L)
                }

                val rolled = Random.nextInt(1, 7)
                val targetIndices = diceIndices(rolled)
                val resultFrame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                targetIndices.forEach { resultFrame[it] = 1f }

                _headlineValue.value = rolled.toString()
                _statusText.value = "Rolled $rolled"

                repeat(2) {
                    glyphController.setChannels(resultFrame)
                    hapticHeavy()
                    delay(130L)
                    glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                    delay(80L)
                }
                glyphController.setChannels(resultFrame)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isBusy.value = false
            }
        }
    }

    private fun diceIndices(value: Int): IntArray = when (value.coerceIn(1, 6)) {
        1 -> intArrayOf(10)
        2 -> intArrayOf(4, 15)
        3 -> intArrayOf(2, 10, 17)
        4 -> intArrayOf(2, 7, 12, 17)
        5 -> intArrayOf(1, 5, 10, 14, 18)
        else -> intArrayOf(1, 4, 8, 11, 15, 18)
    }

    // ==================== 4. SPIRIT BUBBLE LEVEL ====================

    private fun startSpiritLevelLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            while (isActive && _activeToy.value == GlyphToyType.SPIRIT_LEVEL) {
                val deg = _levelAngleDeg.value
                val locked = _isLevelLocked.value
                _headlineValue.value = "${"%.1f".format(abs(deg))}°"
                _statusText.value = if (locked) "Locked flat (±1°)" else "Tilt until centered"

                // Map -45°..+45° smoothly onto Arc C (0..19), center at 9.5 (C10/C11)
                val norm = (deg / 45f).coerceIn(-1f, 1f)
                val bubbleCenter = 9.5f + norm * 9.5f
                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                for (i in GlyphMapping.C_RANGE) {
                    val d = abs(i - bubbleCenter)
                    frame[i] = if (locked && (i == 9 || i == 10)) {
                        1f
                    } else if (locked && (i == 8 || i == 11)) {
                        0.45f
                    } else {
                        exp(-(d * d) / 2.2f).coerceIn(0f, 1f)
                    }
                }
                glyphController.setChannels(frame)
                delay(30L)
            }
        }
    }

    // ==================== 5. 2-PLAYER TUG-OF-WAR ====================

    private fun renderTugFrame(frontier: Int, pulse: Boolean) {
        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        for (i in 0 until GlyphMapping.CHANNEL_COUNT) {
            frame[i] = when {
                i == frontier - 1 || i == frontier -> if (pulse) 1f else 0.92f
                i < frontier -> 0.40f
                else -> 0.08f
            }
        }
        glyphController.setChannels(frame)
    }

    private fun finishTugOfWar(winner: Int) {
        _tugWinner.value = winner
        _statusText.value = "Player $winner wins!"
        _headlineValue.value = "P$winner"
        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                val allOn = FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f }
                val allOff = FloatArray(GlyphMapping.CHANNEL_COUNT)
                repeat(4) {
                    glyphController.setChannels(allOn)
                    hapticHeavy()
                    delay(120L)
                    glyphController.setChannels(allOff)
                    delay(90L)
                }
                glyphController.setChannels(if (winner == 1) allOn else allOff)
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    // ==================== 6. DAYLIGHT / SUN ARC ====================

    private fun startDaylightArcLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            while (isActive && _activeToy.value == GlyphToyType.DAYLIGHT_ARC) {
                renderDaylightNow()
                delay(10_000L)
            }
        }
    }

    private fun renderDaylightNow() {
        val (sunPos, label) = computeDaylightPosition()
        val cal = Calendar.getInstance()
        val hh = cal.get(Calendar.HOUR_OF_DAY)
        val mm = cal.get(Calendar.MINUTE)
        _headlineValue.value = "%02d:%02d".format(hh, mm)
        _statusText.value = label

        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        if (sunPos != null) {
            for (i in GlyphMapping.C_RANGE) {
                val d = abs(i - sunPos)
                val ambient = if (i <= sunPos) 0.14f else 0.02f
                frame[i] = maxOf(ambient, exp(-(d * d) / 3.2f)).coerceIn(0f, 1f)
            }
        } else {
            // Nighttime calm dim dot on C10
            frame[9] = 0.16f
            frame[10] = 0.16f
        }
        glyphController.setChannels(frame)
    }

    private fun computeDaylightPosition(): Pair<Float?, String> {
        val cal = Calendar.getInstance()
        val minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val startMin = 6 * 60 // 6:00 AM
        val endMin = 22 * 60  // 10:00 PM
        return if (minutes in startMin..endMin) {
            val t = (minutes - startMin).toFloat() / (endMin - startMin).toFloat()
            val pos = t * 19f
            pos to "${(t * 100).toInt()}% of daylight arc"
        } else {
            null to "Night rest (6 AM – 10 PM)"
        }
    }

    // ==================== 7. GLYPH PET (MOOD CREATURE) ====================

    private fun triggerPetDizzy() {
        petDizzyUntilMs = System.currentTimeMillis() + 2200L
        _headlineValue.value = "Dizzy"
        _statusText.value = "Whoa! Spinning…"
        hapticClick()
    }

    private fun startPetLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            var tick = 0
            while (isActive && _activeToy.value == GlyphToyType.GLYPH_PET) {
                val now = System.currentTimeMillis()
                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)

                when {
                    now < petDizzyUntilMs -> {
                        // Dizzy ripple swirl across all 36 LEDs
                        val head1 = (tick * 3) % GlyphMapping.CHANNEL_COUNT
                        val head2 = (head1 + 18) % GlyphMapping.CHANNEL_COUNT
                        for (t in 0..4) {
                            frame[(head1 - t + 36) % 36] = maxOf(frame[(head1 - t + 36) % 36], exp(-t * 0.45f))
                            frame[(head2 - t + 36) % 36] = maxOf(frame[(head2 - t + 36) % 36], exp(-t * 0.45f))
                        }
                        _headlineValue.value = "Dizzy"
                        _statusText.value = "Settle down…"
                    }

                    petCharging -> {
                        // Happy charging dance across C, A, and B
                        val bounce = ((sin(tick * 0.42) + 1.0) * 0.5).toFloat()
                        val cCenter = 4f + bounce * 11f
                        for (i in GlyphMapping.C_RANGE) {
                            frame[i] = exp(-((i - cCenter) * (i - cCenter)) / 5f)
                        }
                        val aDance = ((sin(tick * 0.42 + 1.2) + 1.0) * 0.5).toFloat()
                        for (i in GlyphMapping.A_RANGE) {
                            frame[i] = 0.25f + aDance * 0.72f
                        }
                        for (i in GlyphMapping.B_RANGE) {
                            frame[i] = 0.35f + bounce * 0.65f
                        }
                        _headlineValue.value = "Happy"
                        _statusText.value = "Charging dance"
                    }

                    else -> {
                        // Calm breathing creature with occasional eye blink on A4 & A7
                        val breath = 0.20f + 0.62f * ((sin(tick * 0.14) + 1.0) * 0.5).toFloat()
                        for (i in 6..13) {
                            val dist = abs(i - 9.5f)
                            frame[i] = (breath * (1f - dist * 0.16f)).coerceIn(0.05f, 1f)
                        }
                        val isBlinking = (tick % 46) in 0..2
                        if (!isBlinking) {
                            frame[23] = 0.85f
                            frame[27] = 0.85f
                        }
                        frame[33] = 0.25f * breath
                        _headlineValue.value = "Calm"
                        _statusText.value = "Shake to tease · plug in to dance"
                    }
                }

                glyphController.setChannels(frame)
                tick++
                delay(42L)
            }
        }
    }

    // ==================== SENSORS, BATTERY & HAPTICS ====================

    private fun registerAccelerometer() {
        if (!sensorRegistered && accelerometer != null) {
            sensorRegistered = sensorManager.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_GAME
            )
        }
    }

    private fun unregisterAccelerometer() {
        if (sensorRegistered) {
            sensorManager.unregisterListener(this)
            sensorRegistered = false
        }
    }

    private fun registerChargingReceiver() {
        if (!batteryReceiverRegistered) {
            runCatching {
                appContext.registerReceiver(chargingReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                batteryReceiverRegistered = true
            }
        }
    }

    private fun unregisterChargingReceiver() {
        if (batteryReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(chargingReceiver) }
            batteryReceiverRegistered = false
        }
    }

    private fun readIsChargingNow(): Boolean {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun hapticClick() {
        runCatching {
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        }
    }

    // ==================== 8. LIE DETECTOR / HEARTBEAT FAKE-OUT ====================

    private fun triggerLieDetector() {
        if (_isBusy.value) return
        _isBusy.value = true
        _headlineValue.value = "SCAN"
        _statusText.value = "Hold steady — reading pulse…"

        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                val n = GlyphMapping.CHANNEL_COUNT
                // Rising tension heartbeat beats across 4.4s with accelerating lub-dub haptics.
                val beatIntervals = longArrayOf(680L, 580L, 500L, 430L, 360L, 310L, 260L)
                for ((idx, waitMs) in beatIntervals.withIndex()) {
                    val intensity = (0.35f + idx * 0.1f).coerceAtMost(1f)
                    val frame = FloatArray(n) { ch ->
                        when (ch) {
                            in GlyphMapping.C_RANGE -> intensity * 0.85f
                            in GlyphMapping.A_RANGE -> intensity * 0.55f
                            else -> intensity
                        }
                    }
                    glyphController.setChannels(frame)
                    hapticHeartbeat()
                    delay(120L)
                    glyphController.setChannels(FloatArray(n) { intensity * 0.15f })
                    delay((waitMs - 120L).coerceAtLeast(110L))
                }

                val isTruth = lieRiggedOutcome ?: Random.nextBoolean()
                lieRiggedOutcome = null

                if (isTruth) {
                    _headlineValue.value = "TRUTH"
                    _statusText.value = "Steady signal confirmed"
                    hapticClick()
                    glyphController.setChannels(FloatArray(n) { 0.92f })
                    delay(2_200L)
                } else {
                    _headlineValue.value = "LIE"
                    _statusText.value = "Spike detected on Strip B"
                    val off = FloatArray(n)
                    repeat(7) {
                        val bChaotic = FloatArray(n)
                        for (i in GlyphMapping.B_RANGE) {
                            bChaotic[i] = if (Random.nextFloat() > 0.2f) 1f else 0.1f
                        }
                        glyphController.setChannels(bChaotic)
                        hapticHeavy()
                        delay(85L)
                        glyphController.setChannels(off)
                        delay(65L)
                    }
                    val bSolid = FloatArray(n)
                    for (i in GlyphMapping.B_RANGE) bSolid[i] = 1f
                    glyphController.setChannels(bSolid)
                    delay(1_000L)
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isBusy.value = false
            }
        }
    }

    // ==================== 9. AIR-DRUM / BEAT TAPPER ====================

    private fun startAirDrumLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            while (isActive && _activeToy.value == GlyphToyType.AIR_DRUM) {
                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                if (kickEnv > 0.02f) {
                    for (i in GlyphMapping.C_RANGE) frame[i] = kickEnv
                    kickEnv *= 0.72f
                } else {
                    kickEnv = 0f
                }
                if (snareEnv > 0.02f) {
                    for (i in GlyphMapping.A_RANGE) frame[i] = snareEnv
                    snareEnv *= 0.66f
                } else {
                    snareEnv = 0f
                }
                if (hatEnv > 0.02f) {
                    for (i in GlyphMapping.B_RANGE) frame[i] = hatEnv
                    hatEnv *= 0.56f
                } else {
                    hatEnv = 0f
                }
                glyphController.setChannels(frame)
                delay(24L)
            }
        }
    }

    // ==================== 10. GLYPH CLOCK (PHONE 3 STYLE) ====================

    private fun startClockLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            while (isActive && _activeToy.value == GlyphToyType.GLYPH_CLOCK) {
                renderClockNow()
                delay(200L)
            }
        }
    }

    private fun renderClockNow() {
        val cal = Calendar.getInstance()
        val hh24 = cal.get(Calendar.HOUR_OF_DAY)
        val hh12 = (cal.get(Calendar.HOUR)).let { if (it == 0) 12 else it }
        val mm = cal.get(Calendar.MINUTE)
        val ss = cal.get(Calendar.SECOND)
        val ms = cal.get(Calendar.MILLISECOND)
        _headlineValue.value = "%02d:%02d:%02d".format(hh24, mm, ss)
        _statusText.value = "C: Hour ($hh12) · A: Min ($mm) · B: Sec"

        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        // Hours filled smoothly along Arc C (1..12 mapped across 0..19)
        val hourMaxIdx = ((hh12 / 12f) * 19f).toInt().coerceIn(0, 19)
        for (i in 0..hourMaxIdx) {
            frame[i] = if (i == hourMaxIdx) 1f else 0.34f
        }
        // Minutes glow along Arc A (0..59 mapped across 20..30)
        val minPos = 20f + (mm / 59f) * 10f
        for (i in GlyphMapping.A_RANGE) {
            val d = abs(i - minPos)
            frame[i] = exp(-(d * d) / 1.8f).coerceIn(0f, 1f)
        }
        // Live seconds heartbeat pulse on Strip B
        val secPhase = (ss + ms / 1000f) / 60f * 4f
        val pulseIdx = 31 + ((ss % 5))
        val subPulse = 1f - (ms / 1000f)
        for (i in GlyphMapping.B_RANGE) {
            frame[i] = if (i == pulseIdx) (0.35f + subPulse * 0.65f) else (0.08f + (sin(secPhase) * 0.04f).coerceAtLeast(0f))
        }
        glyphController.setChannels(frame)
    }

    // ==================== 11. ROCK · PAPER · SCISSORS ====================

    private fun triggerRps() {
        if (_isBusy.value) return
        _isBusy.value = true
        _headlineValue.value = "3…"
        _statusText.value = "Ready!"
        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                val n = GlyphMapping.CHANNEL_COUNT
                // 3-beat countdown: Strip B -> Arc A -> Arc C
                val beats = listOf(
                    "3" to GlyphMapping.B_RANGE,
                    "2" to GlyphMapping.A_RANGE,
                    "1" to GlyphMapping.C_RANGE
                )
                for ((label, range) in beats) {
                    _headlineValue.value = label
                    _statusText.value = "Shake…"
                    val beatFrame = FloatArray(n)
                    for (i in range) beatFrame[i] = 1f
                    glyphController.setChannels(beatFrame)
                    hapticClick()
                    delay(260L)
                    glyphController.setChannels(FloatArray(n))
                    delay(170L)
                }

                when (Random.nextInt(3)) {
                    0 -> { // ROCK — dense solid Strip B
                        _headlineValue.value = "ROCK"
                        _statusText.value = "Solid Strip B"
                        val f = FloatArray(n)
                        for (i in GlyphMapping.B_RANGE) f[i] = 1f
                        repeat(2) {
                            glyphController.setChannels(f)
                            hapticHeavy()
                            delay(160L)
                            glyphController.setChannels(FloatArray(n))
                            delay(90L)
                        }
                        glyphController.setChannels(f)
                    }

                    1 -> { // PAPER — wide full Arc C sheet
                        _headlineValue.value = "PAPER"
                        _statusText.value = "Full Arc C sheet"
                        val f = FloatArray(n)
                        for (i in GlyphMapping.C_RANGE) f[i] = 1f
                        repeat(2) {
                            glyphController.setChannels(f)
                            hapticClick()
                            delay(160L)
                            glyphController.setChannels(FloatArray(n))
                            delay(90L)
                        }
                        glyphController.setChannels(f)
                    }

                    else -> { // SCISSORS — twin V-blades on Arc A ends
                        _headlineValue.value = "SCISSORS"
                        _statusText.value = "Split blades on Arc A"
                        val f = FloatArray(n)
                        for (i in 20..22) f[i] = 1f
                        for (i in 28..30) f[i] = 1f
                        repeat(2) {
                            glyphController.setChannels(f)
                            hapticTick()
                            delay(160L)
                            glyphController.setChannels(FloatArray(n))
                            delay(90L)
                        }
                        glyphController.setChannels(f)
                    }
                }
                delay(1_200L)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isBusy.value = false
            }
        }
    }

    // ==================== 12. NORTH COMPASS ====================

    private fun updateCompassHeading(rawAzimuthDeg: Float) {
        val diff = ((rawAzimuthDeg - smoothedCompassDeg + 540f) % 360f) - 180f
        smoothedCompassDeg = (smoothedCompassDeg + diff * 0.22f + 360f) % 360f
        compassHeadingDeg = smoothedCompassDeg
        val distNorth = minOf(smoothedCompassDeg, 360f - smoothedCompassDeg)
        val facingNorth = distNorth <= 5f
        if (facingNorth && !wasFacingNorth) {
            hapticTick()
        }
        wasFacingNorth = facingNorth
    }

    private fun startCompassLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            while (isActive && _activeToy.value == GlyphToyType.COMPASS) {
                val heading = compassHeadingDeg
                val cardinal = when {
                    heading < 22.5f || heading >= 337.5f -> "N"
                    heading < 67.5f -> "NE"
                    heading < 112.5f -> "E"
                    heading < 157.5f -> "SE"
                    heading < 202.5f -> "S"
                    heading < 247.5f -> "SW"
                    heading < 292.5f -> "W"
                    else -> "NW"
                }
                val distNorth = minOf(heading, 360f - heading)
                val lockedN = distNorth <= 5f
                _headlineValue.value = "${heading.toInt()}° $cardinal"
                _statusText.value = if (lockedN) "Locked on North" else "Turn toward top of ring"

                // Point the glowing North bead around the C + A ring opposite the phone heading.
                val northWorldAngleDeg = GlyphMapping.normalizeAngle(270f - heading)
                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                var bestIdx = 19
                var bestDist = 999f
                for (seg in GlyphMapping.segments) {
                    val d = GlyphMapping.angularDistance(seg.centerAngleDeg, northWorldAngleDeg)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = seg.index
                    }
                    if (seg.index in GlyphMapping.C_RANGE || seg.index in GlyphMapping.A_RANGE) {
                        frame[seg.index] = exp(-(d * d) / 140f).coerceIn(0f, 1f)
                    }
                }
                if (lockedN) {
                    frame[19] = 1f
                    frame[20] = 1f
                    frame[33] = 0.55f
                } else {
                    frame[bestIdx] = maxOf(frame[bestIdx], 0.95f)
                }
                glyphController.setChannels(frame)
                delay(40L)
            }
        }
    }

    private fun registerCompassSensors() {
        if (compassRegistered) return
        runCatching {
            if (rotationVectorSensor != null) {
                sensorManager.registerListener(this, rotationVectorSensor, SensorManager.SENSOR_DELAY_GAME)
                compassRegistered = true
            } else if (accelerometer != null && magnetometer != null) {
                sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
                sensorManager.registerListener(this, magnetometer, SensorManager.SENSOR_DELAY_GAME)
                compassRegistered = true
            }
        }
    }

    private fun unregisterCompassSensors() {
        if (compassRegistered) {
            runCatching { sensorManager.unregisterListener(this) }
            compassRegistered = false
        }
    }

    // ==================== 13. STOPWATCH (PHONE 3 STYLE) ====================

    private fun startStopwatchLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            while (isActive && _activeToy.value == GlyphToyType.STOPWATCH) {
                val elapsedMs = if (_stopwatchRunning.value) {
                    stopwatchAccumulatedMs + (System.currentTimeMillis() - stopwatchStartedAtMs).coerceAtLeast(0L)
                } else {
                    stopwatchAccumulatedMs
                }
                val totalTenths = elapsedMs / 100L
                val tenths = (totalTenths % 10L).toInt()
                val totalSec = elapsedMs / 1000L
                val sec = (totalSec % 60L).toInt()
                val min = (totalSec / 60L).toInt()
                _headlineValue.value = "%02d:%02d.%d".format(min, sec, tenths)

                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                val progress = ((elapsedMs % 60_000L) / 60_000f)
                val headSlot = (progress * spinRing.size).toInt().coerceIn(0, spinRing.lastIndex)
                for (k in 0..headSlot) {
                    val tailFade = if (k == headSlot) 1f else 0.16f + 0.35f * (k.toFloat() / spinRing.size)
                    frame[spinRing[k]] = tailFade
                }
                // Count elapsed minutes along Strip B (up to 5 minutes displayed directly)
                val minLit = min.coerceAtMost(GlyphMapping.B_RANGE.count())
                for (m in 0 until minLit) {
                    frame[GlyphMapping.B_RANGE.first + m] = 0.95f
                }
                glyphController.setChannels(frame)
                delay(50L)
            }
        }
    }

    // ==================== 14. BATTERY ORB (PHONE 3 STYLE) ====================

    private fun startBatteryOrbLoop() {
        activeJob?.cancel()
        activeJob = scope.launch {
            var tick = 0
            while (isActive && _activeToy.value == GlyphToyType.BATTERY_ORB) {
                renderBatteryOrbNow(tick)
                tick++
                delay(120L)
            }
        }
    }

    private fun renderBatteryOrbNow(tick: Int) {
        val pct = readBatteryPercentNow()
        val charging = petCharging
        _headlineValue.value = "$pct%"
        _statusText.value = if (charging) "Charging flow active" else "Arc C battery gauge"

        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        val litCount = ((pct / 100f) * GlyphMapping.C_RANGE.count()).toInt().coerceIn(0, GlyphMapping.C_RANGE.count())
        for (i in 0 until litCount) {
            frame[i] = if (charging && i == (tick % litCount.coerceAtLeast(1))) 1f else 0.72f
        }
        if (charging) {
            // Flowing charge ripple along Strip B
            val wavePos = tick % GlyphMapping.B_RANGE.count()
            for (k in 0 until GlyphMapping.B_RANGE.count()) {
                val dist = abs(k - wavePos)
                frame[GlyphMapping.B_RANGE.first + k] = (1f - dist * 0.35f).coerceIn(0.15f, 1f)
            }
        } else if (pct <= 15) {
            // Subtle low-battery warning blink on B3
            frame[33] = if ((tick / 4) % 2 == 0) 1f else 0.1f
        }
        glyphController.setChannels(frame)
    }

    private fun readBatteryPercentNow(): Int {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        return if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
    }

    private fun hapticHeartbeat() {
        runCatching {
            vibrator?.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 45L, 70L, 60L),
                    intArrayOf(0, 180, 0, 255),
                    -1
                )
            )
        }
    }

    private fun hapticTick() {
        runCatching {
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }

    private fun hapticHeavy() {
        runCatching {
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        }
    }

    companion object {
        private const val SHAKE_THRESHOLD_DELTA = 4.6f
        private const val SHAKE_COOLDOWN_MS = 850L
        private const val DRUM_KICK_THRESHOLD = 6.2f
        private const val DRUM_SNARE_THRESHOLD = 5.6f
        private const val DRUM_HAT_THRESHOLD = 5.0f
        private const val DRUM_COOLDOWN_MS = 135L

        private val YES_PHRASES = listOf("It is certain", "Signs point to yes", "Without a doubt", "Count on it")
        private val NO_PHRASES = listOf("Outlook not so good", "Don't count on it", "My reply is no", "Very doubtful")
        private val MAYBE_PHRASES = listOf("Ask again later", "Cannot predict now", "Hazy, try again", "Wait and see")
    }
}

enum class DrumPad {
    KICK,
    SNARE,
    HI_HAT
}
