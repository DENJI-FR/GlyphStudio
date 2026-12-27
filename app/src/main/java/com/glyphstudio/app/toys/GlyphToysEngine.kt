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
    private val vibrator = runCatching {
        (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    }.getOrNull()

    private var sensorRegistered = false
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

    // Pet charging state
    private var petCharging = false
    private var petDizzyUntilMs = 0L

    // Shake detection & level filter state
    private var lastShakeMs = 0L
    private var smoothedAccelMag = SensorManager.GRAVITY_EARTH
    private var smoothedLevelDeg = 0f
    private var wasLevelLocked = false

    val hasAccelerometer: Boolean
        get() = accelerometer != null

    // Ordered clockwise A + C ring indices for Spin the Bottle (31 segments)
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

        if (toy.usesSensor) {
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
        }
    }

    /**
     * Triggers the toy's primary manual action (Shake / Spin / Roll / Rematch / Refresh).
     */
    fun triggerAction() {
        when (_activeToy.value) {
            GlyphToyType.MAGIC_8_BALL -> triggerEightBall()
            GlyphToyType.SPIN_ROULETTE -> triggerSpin()
            GlyphToyType.POCKET_DICE -> triggerDiceRoll()
            GlyphToyType.TUG_OF_WAR -> resetTugOfWar()
            GlyphToyType.DAYLIGHT_ARC -> renderDaylightNow()
            GlyphToyType.GLYPH_PET -> triggerPetDizzy()
            GlyphToyType.SPIRIT_LEVEL, null -> Unit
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
     * Immediately cancels all toy loops, unregisters accelerometer & battery receivers,
     * and optionally turns off all Glyph LEDs.
     */
    fun stop(clearHardware: Boolean = true) {
        activeJob?.cancel()
        activeJob = null
        actionJob?.cancel()
        actionJob = null
        unregisterAccelerometer()
        unregisterChargingReceiver()
        _activeToy.value = null
        _isBusy.value = false
        _isLevelLocked.value = false
        wasLevelLocked = false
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
        }
        return out
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val toy = _activeToy.value ?: return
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

        private val YES_PHRASES = listOf("It is certain", "Signs point to yes", "Without a doubt", "Count on it")
        private val NO_PHRASES = listOf("Outlook not so good", "Don't count on it", "My reply is no", "Very doubtful")
        private val MAYBE_PHRASES = listOf("Ask again later", "Cannot predict now", "Hazy, try again", "Wait and see")
    }
}
