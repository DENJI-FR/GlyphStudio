package com.glyphstudio.app.engine

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.content.ContextCompat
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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Engine for Section 4 Camera, Media & Ambient Flexes:
 * - **Breathing Horizon (Bedside Mode)**: ultra-dim (3%–8%) slow battery % tide on Arc C when charging
 *   face-down at night; shuts off automatically at 100%, unplugged, or turned face-up.
 * - **Radar Sweep (Wi-Fi / BT Scanner)**: sonar sweep around A + C that pings fading flare pixels
 *   mapped to actual nearby Bluetooth LE & Wi-Fi devices.
 * - **Rear Shutter Countdown & Cinema Clapboard Sync**: circular C → A countdown accelerating in
 *   the final 3 seconds + all-36-LED white shutter flash.
 * - **Studio Softbox / Ring Fill**: flicker-free solid 36-LED fill light (10%–100%).
 */
class FlexEngine(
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

    private val spinRing = IntArray(GlyphMapping.C_RANGE.count() + GlyphMapping.A_RANGE.count()) { i ->
        if (i < GlyphMapping.C_RANGE.count()) GlyphMapping.C_RANGE.first + i
        else GlyphMapping.A_RANGE.first + (i - GlyphMapping.C_RANGE.count())
    }

    // --- Bedside Mode ---
    private val _bedsideEnabled = MutableStateFlow(false)
    val bedsideEnabled: StateFlow<Boolean> = _bedsideEnabled.asStateFlow()

    private val _bedsidePreview = MutableStateFlow(false)
    val bedsidePreview: StateFlow<Boolean> = _bedsidePreview.asStateFlow()

    private val _bedsideRendering = MutableStateFlow(false)
    val bedsideRendering: StateFlow<Boolean> = _bedsideRendering.asStateFlow()

    private val _bedsideStatus = MutableStateFlow("Off")
    val bedsideStatus: StateFlow<String> = _bedsideStatus.asStateFlow()

    private var bedsideJob: Job? = null
    private var bedsideReceiverRegistered = false
    private var bedsideSensorRegistered = false
    private var isFaceDown = false
    private var batteryPct = 0
    private var isCharging = false

    // --- Radar Sweep ---
    private val _radarRunning = MutableStateFlow(false)
    val radarRunning: StateFlow<Boolean> = _radarRunning.asStateFlow()

    private val _radarStatus = MutableStateFlow("Idle")
    val radarStatus: StateFlow<String> = _radarStatus.asStateFlow()

    private val _radarDeviceCount = MutableStateFlow(0)
    val radarDeviceCount: StateFlow<Int> = _radarDeviceCount.asStateFlow()

    private var radarJob: Job? = null
    private var wifiReceiverRegistered = false
    private var bleScanning = false
    private val detectedSlots = mutableMapOf<String, Int>() // deviceKey -> ringSlot (0..30)
    private val flareIntensity = FloatArray(spinRing.size)

    // --- Shutter Countdown / Clapboard ---
    private val _shutterRunning = MutableStateFlow(false)
    val shutterRunning: StateFlow<Boolean> = _shutterRunning.asStateFlow()

    private val _shutterCountdownSec = MutableStateFlow(5)
    val shutterCountdownSec: StateFlow<Int> = _shutterCountdownSec.asStateFlow()

    private val _shutterStatus = MutableStateFlow("Ready")
    val shutterStatus: StateFlow<String> = _shutterStatus.asStateFlow()

    private var shutterJob: Job? = null

    // --- Studio Softbox ---
    private val _softboxActive = MutableStateFlow(false)
    val softboxActive: StateFlow<Boolean> = _softboxActive.asStateFlow()

    private val _softboxBrightness = MutableStateFlow(0.70f)
    val softboxBrightness: StateFlow<Float> = _softboxBrightness.asStateFlow()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            parseBatteryIntent(intent)
            evaluateBedsideState()
        }
    }

    private val wifiScanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            ingestWifiResults()
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val addr = result?.device?.address ?: return
            synchronized(detectedSlots) {
                detectedSlots[addr] = slotForKey(addr)
            }
            updateRadarSummary()
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results ?: return
            synchronized(detectedSlots) {
                results.forEach { res ->
                    val addr = res.device?.address ?: return@forEach
                    detectedSlots[addr] = slotForKey(addr)
                }
            }
            updateRadarSummary()
        }
    }

    // ==================== 1. BREATHING HORIZON (BEDSIDE MODE) ====================

    fun setBedsideEnabled(enabled: Boolean) {
        _bedsideEnabled.value = enabled
        if (enabled) {
            registerBedsideMonitors()
            evaluateBedsideState()
        } else {
            _bedsidePreview.value = false
            stopBedsideRender(clearHardware = true)
            unregisterBedsideMonitors()
            _bedsideStatus.value = "Off"
        }
    }

    fun setBedsidePreview(preview: Boolean) {
        _bedsidePreview.value = preview
        if (preview) {
            parseBatteryIntent(appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
            startBedsideRender()
        } else if (!_bedsideEnabled.value) {
            stopBedsideRender(clearHardware = true)
            _bedsideStatus.value = "Off"
        } else {
            evaluateBedsideState()
        }
    }

    fun isBedsideHoldingHardware(): Boolean = _bedsideRendering.value || (_bedsideEnabled.value && isCharging)

    private fun evaluateBedsideState() {
        if (_bedsidePreview.value) {
            startBedsideRender()
            return
        }
        if (!_bedsideEnabled.value) {
            stopBedsideRender(clearHardware = false)
            _bedsideStatus.value = "Off"
            return
        }
        when {
            !isCharging -> {
                stopBedsideRender(clearHardware = true)
                _bedsideStatus.value = "Waiting for charger ($batteryPct%)"
            }

            batteryPct >= 100 -> {
                stopBedsideRender(clearHardware = true)
                _bedsideStatus.value = "Charged 100% — LEDs off"
            }

            !isFaceDown -> {
                stopBedsideRender(clearHardware = true)
                _bedsideStatus.value = "Charging $batteryPct% — flip face-down"
            }

            else -> {
                startBedsideRender()
            }
        }
    }

    private fun startBedsideRender() {
        if (bedsideJob?.isActive == true) return
        _bedsideRendering.value = true
        bedsideJob = scope.launch {
            var phase = 0.0
            try {
                while (isActive && (_bedsidePreview.value || (_bedsideEnabled.value && isCharging && isFaceDown && batteryPct < 100))) {
                    // Ultra-dim night breathing tide: 3%..8%
                    val level = (0.03f + 0.05f * ((sin(phase) + 1.0) * 0.5).toFloat()).coerceIn(0.03f, 0.08f)
                    val exactLit = (batteryPct / 100f) * GlyphMapping.C_RANGE.count()
                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    for (k in 0 until GlyphMapping.C_RANGE.count()) {
                        val diff = exactLit - k
                        frame[GlyphMapping.C_RANGE.first + k] = when {
                            diff >= 1f -> level
                            diff > 0f -> level * diff
                            else -> 0f
                        }
                    }
                    glyphController.setChannels(frame)
                    val pctDisplay = (level * 100f).roundToInt()
                    _bedsideStatus.value = if (_bedsidePreview.value) {
                        "Preview · $batteryPct% tide ($pctDisplay% glow)"
                    } else {
                        "Bedside active · $batteryPct% ($pctDisplay% glow)"
                    }
                    phase += 0.14
                    delay(120L)
                }
                if (!_bedsidePreview.value && batteryPct >= 100) {
                    _bedsideStatus.value = "Charged 100% — auto-shutoff"
                    glyphController.turnOff(force = false)
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _bedsideRendering.value = false
            }
        }
    }

    private fun stopBedsideRender(clearHardware: Boolean) {
        bedsideJob?.cancel()
        bedsideJob = null
        _bedsideRendering.value = false
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    private fun registerBedsideMonitors() {
        if (!bedsideReceiverRegistered) {
            runCatching {
                val sticky = appContext.registerReceiver(
                    batteryReceiver,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
                parseBatteryIntent(sticky)
                bedsideReceiverRegistered = true
            }
        }
        if (!bedsideSensorRegistered && accelerometer != null) {
            bedsideSensorRegistered = sensorManager.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_NORMAL
            )
        }
    }

    private fun unregisterBedsideMonitors() {
        if (bedsideReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(batteryReceiver) }
            bedsideReceiverRegistered = false
        }
        if (bedsideSensorRegistered) {
            sensorManager.unregisterListener(this)
            bedsideSensorRegistered = false
        }
        isFaceDown = false
    }

    private fun parseBatteryIntent(intent: Intent?) {
        intent ?: return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (level >= 0 && scale > 0) {
            batteryPct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        }
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val az = event.values[2]
        val faceDownNow = az < -7.5f
        if (faceDownNow != isFaceDown) {
            isFaceDown = faceDownNow
            evaluateBedsideState()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ==================== 2. RADAR SWEEP (WI-FI / BT SCANNER) ====================

    fun startRadar() {
        stopShutter(clearHardware = false)
        stopSoftbox(clearHardware = false)
        stopRadar(clearHardware = false)

        synchronized(detectedSlots) { detectedSlots.clear() }
        flareIntensity.fill(0f)
        _radarRunning.value = true
        _radarDeviceCount.value = 0

        val btOk = hasPermission(Manifest.permission.BLUETOOTH_SCAN)
        val locOk = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

        if (locOk) {
            startWifiScan()
        }
        if (btOk) {
            startBleScan()
        }
        ingestBondedBluetoothIfPermitted()
        updateRadarSummary()

        radarJob = scope.launch {
            var headFloat = 0f
            var lastHead = -1
            val len = spinRing.size
            try {
                while (isActive) {
                    headFloat = (headFloat + 0.55f) % len
                    val head = headFloat.toInt()
                    if (head != lastHead) {
                        lastHead = head
                        val slotsSnapshot = synchronized(detectedSlots) { detectedSlots.values.toList() }
                        if (head in slotsSnapshot) {
                            flareIntensity[head] = 1f
                        }
                    }

                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    // Sweep beam + short trailing tail across A + C
                    for (t in 0..4) {
                        val slot = (head - t + len) % len
                        frame[spinRing[slot]] = maxOf(frame[spinRing[slot]], exp(-t * 0.65f) * 0.72f)
                    }
                    // Persistent fading flare pings at detected device slots
                    for (s in 0 until len) {
                        if (flareIntensity[s] > 0.02f) {
                            frame[spinRing[s]] = maxOf(frame[spinRing[s]], flareIntensity[s])
                            flareIntensity[s] *= 0.94f
                        } else {
                            flareIntensity[s] = 0f
                        }
                    }
                    glyphController.setChannels(frame)
                    delay(36L)
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun stopRadar(clearHardware: Boolean = false) {
        radarJob?.cancel()
        radarJob = null
        stopBleScan()
        if (wifiReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(wifiScanReceiver) }
            wifiReceiverRegistered = false
        }
        _radarRunning.value = false
        _radarStatus.value = "Idle"
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWifiScan() {
        runCatching {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            if (!wifiReceiverRegistered) {
                appContext.registerReceiver(
                    wifiScanReceiver,
                    IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                )
                wifiReceiverRegistered = true
            }
            ingestWifiResults()
            @Suppress("DEPRECATION")
            wifiManager.startScan()
        }
    }

    @SuppressLint("MissingPermission")
    private fun ingestWifiResults() {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            return
        }
        runCatching {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val results = wifiManager.scanResults ?: return
            synchronized(detectedSlots) {
                results.take(18).forEach { ap ->
                    val key = "w_${ap.BSSID}"
                    detectedSlots[key] = slotForKey(key)
                }
            }
            updateRadarSummary()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        runCatching {
            val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
            val scanner = bm.adapter?.bluetoothLeScanner ?: return
            scanner.startScan(bleScanCallback)
            bleScanning = true
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        if (!bleScanning) return
        runCatching {
            val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
            bm.adapter?.bluetoothLeScanner?.stopScan(bleScanCallback)
        }
        bleScanning = false
    }

    @SuppressLint("MissingPermission")
    private fun ingestBondedBluetoothIfPermitted() {
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) return
        runCatching {
            val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
            val bonded = bm.adapter?.bondedDevices ?: return
            synchronized(detectedSlots) {
                bonded.forEach { dev ->
                    val key = "b_${dev.address}"
                    detectedSlots[key] = slotForKey(key)
                }
            }
        }
    }

    private fun updateRadarSummary() {
        val count = synchronized(detectedSlots) { detectedSlots.size }
        _radarDeviceCount.value = count
        val btOk = hasPermission(Manifest.permission.BLUETOOTH_SCAN)
        val locOk = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        _radarStatus.value = when {
            !btOk && !locOk -> "Sweep only — grant BT & Location"
            count == 0 -> "Scanning A + C…"
            else -> "$count nearby signal${if (count == 1) "" else "s"} locked"
        }
    }

    private fun slotForKey(key: String): Int = abs(key.hashCode()) % spinRing.size

    // ==================== 3. SHUTTER COUNTDOWN & CINEMA CLAPBOARD ====================

    fun setShutterCountdownSeconds(seconds: Int) {
        _shutterCountdownSec.value = seconds.coerceIn(3, 15)
    }

    fun startShutterCountdown(seconds: Int = _shutterCountdownSec.value) {
        stopRadar(clearHardware = false)
        stopSoftbox(clearHardware = false)
        shutterJob?.cancel()
        _shutterRunning.value = true
        val totalMs = seconds.coerceIn(3, 15) * 1000L

        shutterJob = scope.launch {
            try {
                val start = System.currentTimeMillis()
                var lastSecShown = -1
                while (isActive) {
                    val elapsed = System.currentTimeMillis() - start
                    val remainMs = (totalMs - elapsed).coerceAtLeast(0L)
                    if (remainMs <= 0L) break

                    val remainSec = ((remainMs + 999L) / 1000L).toInt()
                    val fraction = remainMs.toFloat() / totalMs.toFloat()
                    val speedBoost = if (remainMs <= 3_000L) 1.0 else 0.3
                    val pulse = if (remainMs <= 3_000L) {
                        val freq = if (remainMs <= 1_000L) 0.032 else 0.018
                        if (sin(elapsed * freq) > -0.1) 1f else 0.15f
                    } else {
                        0.82f
                    }

                    val exactLit = fraction * spinRing.size
                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    for (k in spinRing.indices) {
                        val diff = exactLit - k
                        frame[spinRing[k]] = when {
                            diff >= 1f -> pulse
                            diff > 0f -> diff * pulse
                            else -> 0f
                        }
                    }
                    if (remainSec <= 3) {
                        frame[GlyphMapping.B_RANGE.first + 2] = pulse
                    }
                    glyphController.setChannels(frame)
                    if (remainSec != lastSecShown) {
                        lastSecShown = remainSec
                        _shutterStatus.value = "Shutter in ${remainSec}s"
                        if (remainSec <= 3) hapticTick()
                    }
                    delay(if (speedBoost > 0.5) 35L else 60L)
                }

                // All-36-LED white shutter flash!
                _shutterStatus.value = "FLASH"
                hapticClick()
                glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f })
                delay(240L)
                glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                _shutterStatus.value = "Captured"
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _shutterRunning.value = false
            }
        }
    }

    fun triggerCinemaClapboard() {
        stopRadar(clearHardware = false)
        stopSoftbox(clearHardware = false)
        shutterJob?.cancel()
        _shutterRunning.value = true

        shutterJob = scope.launch {
            try {
                // 3-2-1 visual slate beats on Strip B
                for (beat in 3 downTo 1) {
                    _shutterStatus.value = "Slate $beat"
                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    val end = (GlyphMapping.B_RANGE.first + beat * 2 - 1).coerceAtMost(GlyphMapping.B_RANGE.last)
                    for (i in GlyphMapping.B_RANGE.first..end) frame[i] = 0.9f
                    glyphController.setChannels(frame)
                    hapticTick()
                    delay(260L)
                    glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                    delay(240L)
                }
                // Crisp single-frame 36-LED sync slate flash
                _shutterStatus.value = "CLAP!"
                hapticHeavy()
                glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f })
                delay(110L)
                glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT))
                _shutterStatus.value = "Synced"
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _shutterRunning.value = false
            }
        }
    }

    fun stopShutter(clearHardware: Boolean = false) {
        shutterJob?.cancel()
        shutterJob = null
        _shutterRunning.value = false
        _shutterStatus.value = "Ready"
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    // ==================== 4. STUDIO SOFTBOX / RING FILL ====================

    fun setSoftboxBrightness(value: Float) {
        val clamped = value.coerceIn(0.10f, 1.0f)
        _softboxBrightness.value = clamped
        if (_softboxActive.value) {
            pushSoftboxFrame(clamped)
        }
    }

    fun toggleSoftbox(enable: Boolean = !_softboxActive.value) {
        if (enable) {
            stopRadar(clearHardware = false)
            stopShutter(clearHardware = false)
            _softboxActive.value = true
            pushSoftboxFrame(_softboxBrightness.value)
        } else {
            stopSoftbox(clearHardware = true)
        }
    }

    fun stopSoftbox(clearHardware: Boolean = false) {
        _softboxActive.value = false
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    private fun pushSoftboxFrame(level: Float) {
        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT) { level }
        glyphController.setChannels(frame)
    }

    // ==================== CLEANUP ====================

    fun stopForegroundOnly(clearHardware: Boolean = false) {
        stopRadar(clearHardware = false)
        stopShutter(clearHardware = false)
        stopSoftbox(clearHardware = false)
        if (!isBedsideHoldingHardware() && clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun stopAll(clearHardware: Boolean = false) {
        stopRadar(clearHardware = false)
        stopShutter(clearHardware = false)
        stopSoftbox(clearHardware = false)
        _bedsidePreview.value = false
        stopBedsideRender(clearHardware = false)
        unregisterBedsideMonitors()
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun resetToDefaults() {
        _bedsideEnabled.value = false
        _softboxBrightness.value = 0.70f
        _shutterCountdownSec.value = 5
        stopAll(clearHardware = true)
        _bedsideStatus.value = "Off"
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    private fun hapticTick() {
        runCatching { vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) }
    }

    private fun hapticClick() {
        runCatching { vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)) }
    }

    private fun hapticHeavy() {
        runCatching { vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)) }
    }
}
