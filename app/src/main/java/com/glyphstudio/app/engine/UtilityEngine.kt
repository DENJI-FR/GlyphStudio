package com.glyphstudio.app.engine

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
import kotlin.math.sin

/**
 * Utility engines for Battery Progress Gauge (Arc C `0..19`), Pomodoro / Focus Countdown Timer,
 * and optional Flip-to-Glyph face-down trigger.
 */
class UtilityEngine(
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

    private var batteryJob: Job? = null
    private var timerJob: Job? = null
    private var flipSensorRegistered = false
    private var faceDownSinceMs = 0L
    private var flipTriggeredThisDrop = false

    private val _batteryPercent = MutableStateFlow(readBattery().first)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    private val _isCharging = MutableStateFlow(readBattery().second)
    val isCharging: StateFlow<Boolean> = _isCharging.asStateFlow()

    private val _batteryGaugeActive = MutableStateFlow(false)
    val batteryGaugeActive: StateFlow<Boolean> = _batteryGaugeActive.asStateFlow()

    private val _timerDurationSec = MutableStateFlow(25 * 60)
    val timerDurationSec: StateFlow<Int> = _timerDurationSec.asStateFlow()

    private val _timerRemainingSec = MutableStateFlow(25 * 60)
    val timerRemainingSec: StateFlow<Int> = _timerRemainingSec.asStateFlow()

    private val _timerRunning = MutableStateFlow(false)
    val timerRunning: StateFlow<Boolean> = _timerRunning.asStateFlow()

    private val _flipToGlyphEnabled = MutableStateFlow(false)
    val flipToGlyphEnabled: StateFlow<Boolean> = _flipToGlyphEnabled.asStateFlow()

    fun refreshBattery() {
        val (pct, charging) = readBattery()
        _batteryPercent.value = pct
        _isCharging.value = charging
    }

    fun setFlipToGlyphEnabled(enabled: Boolean) {
        _flipToGlyphEnabled.value = enabled
        if (enabled) {
            registerFlipSensor()
        } else {
            unregisterFlipSensor()
        }
    }

    fun startBatteryGauge() {
        stopTimer(clearHardware = false)
        batteryJob?.cancel()
        _batteryGaugeActive.value = true
        batteryJob = scope.launch {
            var tick = 0
            while (isActive) {
                val (pct, charging) = readBattery()
                _batteryPercent.value = pct
                _isCharging.value = charging

                val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                val exactLit = (pct / 100f) * GlyphMapping.C_RANGE.count()
                for (k in 0 until GlyphMapping.C_RANGE.count()) {
                    val idx = GlyphMapping.C_RANGE.first + k
                    val diff = exactLit - k
                    frame[idx] = when {
                        diff >= 1f -> 0.88f
                        diff > 0f -> diff * 0.9f
                        else -> 0f
                    }
                }
                if (charging) {
                    val pulse = 0.35f + 0.65f * ((sin(tick * 0.25) + 1.0) * 0.5).toFloat()
                    val head = (exactLit.toInt()).coerceIn(0, GlyphMapping.C_RANGE.last)
                    frame[head] = maxOf(frame[head], pulse)
                    // Subtle charging indicator on Strip B center.
                    frame[GlyphMapping.B_RANGE.first + 2] = pulse * 0.65f
                }
                glyphController.setChannels(frame)
                tick++
                delay(180L)
            }
        }
    }

    fun stopBatteryGauge(clearHardware: Boolean = false) {
        batteryJob?.cancel()
        batteryJob = null
        _batteryGaugeActive.value = false
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun setTimerPresetMinutes(minutes: Int) {
        val clamped = (minutes * 60).coerceIn(10, 120 * 60)
        _timerDurationSec.value = clamped
        if (!_timerRunning.value) {
            _timerRemainingSec.value = clamped
        }
    }

    fun setTimerCustomSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(5, 120 * 60)
        _timerDurationSec.value = clamped
        if (!_timerRunning.value) {
            _timerRemainingSec.value = clamped
        }
    }

    fun startTimer() {
        stopBatteryGauge(clearHardware = false)
        if (_timerRemainingSec.value <= 0) {
            _timerRemainingSec.value = _timerDurationSec.value
        }
        timerJob?.cancel()
        _timerRunning.value = true

        timerJob = scope.launch {
            while (isActive && _timerRemainingSec.value > 0) {
                val total = _timerDurationSec.value.coerceAtLeast(1)
                val remaining = _timerRemainingSec.value
                val fraction = remaining.toFloat() / total.toFloat()
                pushCountdownRing(fraction)
                delay(1000L)
                _timerRemainingSec.value = (remaining - 1).coerceAtLeast(0)
            }
            if (isActive && _timerRemainingSec.value == 0) {
                // Completion pulse burst!
                repeat(4) {
                    glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f })
                    hapticClick()
                    delay(180L)
                    glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT) { 0f })
                    delay(150L)
                }
            }
            _timerRunning.value = false
        }
    }

    fun pauseTimer() {
        timerJob?.cancel()
        timerJob = null
        _timerRunning.value = false
    }

    fun stopTimer(clearHardware: Boolean = false) {
        timerJob?.cancel()
        timerJob = null
        _timerRunning.value = false
        _timerRemainingSec.value = _timerDurationSec.value
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun stopAll(clearHardware: Boolean = false) {
        stopBatteryGauge(clearHardware = false)
        timerJob?.cancel()
        timerJob = null
        _timerRunning.value = false
        unregisterFlipSensor()
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun resumeFlipMonitorIfEnabled() {
        if (_flipToGlyphEnabled.value) {
            registerFlipSensor()
        }
    }

    fun resetToDefaults() {
        _flipToGlyphEnabled.value = false
        stopAll(clearHardware = true)
        _timerDurationSec.value = 25 * 60
        _timerRemainingSec.value = 25 * 60
        refreshBattery()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        if (!_flipToGlyphEnabled.value) return
        val az = event.values[2]
        val now = System.currentTimeMillis()
        if (az < -7.5f) {
            if (faceDownSinceMs == 0L) {
                faceDownSinceMs = now
            } else if (!flipTriggeredThisDrop && now - faceDownSinceMs >= 1_000L) {
                flipTriggeredThisDrop = true
                if (!_timerRunning.value) {
                    hapticClick()
                    startTimer()
                }
            }
        } else if (az > -3.0f) {
            faceDownSinceMs = 0L
            flipTriggeredThisDrop = false
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun registerFlipSensor() {
        if (!flipSensorRegistered && accelerometer != null) {
            flipSensorRegistered = sensorManager.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_NORMAL
            )
        }
    }

    private fun unregisterFlipSensor() {
        if (flipSensorRegistered) {
            sensorManager.unregisterListener(this)
            flipSensorRegistered = false
        }
        faceDownSinceMs = 0L
        flipTriggeredThisDrop = false
    }

    private fun hapticClick() {
        runCatching { vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)) }
    }

    private fun pushCountdownRing(fraction: Float) {
        val exactLit = fraction.coerceIn(0f, 1f) * GlyphMapping.CHANNEL_COUNT
        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        for (i in 0 until GlyphMapping.CHANNEL_COUNT) {
            val diff = exactLit - i
            frame[i] = when {
                diff >= 1f -> 0.85f
                diff > 0f -> diff
                else -> 0f
            }
        }
        glyphController.setChannels(frame)
    }

    private fun readBattery(): Pair<Int, Boolean> {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }
}
