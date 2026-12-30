package com.glyphstudio.app.service

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.MainActivity
import com.glyphstudio.app.R
import com.glyphstudio.app.data.ShakeGlyphDefaults
import com.glyphstudio.app.data.ShakeGlyphMode
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Togglable foreground service (`specialUse`) that listens to the accelerometer for a deliberate
 * double-peak shake and activates the Nothing Phone (3a) rear Glyph LEDs.
 *
 * Safety & lifecycle guarantees:
 * - Controlled persistently by `shakeToGlyphEnabled` in DataStore (default `false`).
 * - Flipping the toggle OFF stops the service, unregisters the [SensorEventListener], cancels any
 *   running pulse/flash animation, and calls `turnOff(force = false)` **only** when Shake itself
 *   turned the LEDs on (never interrupting an active `RecordingIndicatorService` blink on `B1–B5`).
 * - Respects the `allowWhenLocked` toggle using [PowerManager.isInteractive] and
 *   [KeyguardManager.isKeyguardLocked].
 * - Checks `GlyphController.isConnected` and wraps every SDK call in `try/catch` so transient binder
 *   drops never crash the service.
 */
class ShakeGlyphService : Service(), SensorEventListener {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var sensorRegistered = false
    private var powerManager: PowerManager? = null
    private var keyguardManager: KeyguardManager? = null

    private var prefsJob: Job? = null
    private var effectJob: Job? = null

    @Volatile
    private var currentEnabled = false
    @Volatile
    private var currentMode = ShakeGlyphMode.TORCH_TOGGLE
    @Volatile
    private var currentSensitivity = ShakeGlyphDefaults.DEFAULT_SENSITIVITY
    @Volatile
    private var currentBrightness = ShakeGlyphDefaults.DEFAULT_BRIGHTNESS
    @Volatile
    private var currentAllowLocked = ShakeGlyphDefaults.DEFAULT_ALLOW_LOCKED

    @Volatile
    private var explicitStopRequested = false
    @Volatile
    private var hasConfirmedEnabledFromStore = false

    // Tracks ownership so stopping Shake never shuts off LEDs lit by another feature or Rec Indicator.
    @Volatile
    private var didTurnOnGlyph = false
    @Volatile
    private var didTurnOnTorch = false

    // High-pass filtered acceleration peak detector state.
    private var gravityFiltered = SensorManager.GRAVITY_EARTH
    private var lastPeakMs = 0L
    private var peakCount = 0
    private var lastTriggerMs = 0L

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        _isServiceRunning.value = true
        _isEnabled.value = true
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

        createNotificationChannel()
        startForegroundSafe(statusSubtitle = currentNotificationSubtitle())

        if (!app.glyphController.isHardwarePhone3a) {
            Log.i(TAG, "Non-Phone (3a) device detected; ShakeGlyphService stopping.")
            stopSelf()
            return
        }

        app.glyphController.init()
        app.glyphController.ensureSessionOpen()
        registerSensorListener()
        observeSettings()
        ShakeGlyphTileService.requestUpdate(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            explicitStopRequested = true
            currentEnabled = false
            _isEnabled.value = false
            cleanupShakeOutputIfOwned()
            unregisterSensorListener()
            serviceScope.launch {
                runCatching { app.animationStore.setShakeToGlyphEnabled(false) }
                ShakeGlyphTileService.requestUpdate(this@ShakeGlyphService)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        explicitStopRequested = false
        currentEnabled = true
        _isEnabled.value = true
        startForegroundSafe(statusSubtitle = currentNotificationSubtitle())

        runCatching {
            app.glyphController.ensureSessionOpen()
            app.glyphController.refreshSessionIfStale()
        }
        if (!sensorRegistered) {
            registerSensorListener()
        }
        if (prefsJob?.isActive != true) {
            observeSettings()
        }
        ShakeGlyphTileService.requestUpdate(this)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (currentEnabled && _isEnabled.value) {
            startForegroundSafe(statusSubtitle = currentNotificationSubtitle())
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        _isServiceRunning.value = false
        _isEnabled.value = false
        currentEnabled = false
        prefsJob?.cancel()
        unregisterSensorListener()
        cleanupShakeOutputIfOwned()
        serviceScope.cancel()
        ShakeGlyphTileService.requestUpdate(this)
        super.onDestroy()
    }

    private fun observeSettings() {
        prefsJob?.cancel()
        hasConfirmedEnabledFromStore = false
        prefsJob = serviceScope.launch {
            val store = app.animationStore
            combine(
                store.shakeToGlyphEnabledFlow,
                store.shakeGlyphModeFlow,
                store.shakeGlyphSensitivityFlow,
                store.shakeGlyphBrightnessFlow,
                store.shakeGlyphAllowLockedFlow
            ) { enabled, mode, sensitivity, brightness, allowLocked ->
                ShakeConfig(enabled, mode, sensitivity, brightness, allowLocked)
            }.collectLatest { cfg ->
                val modeChanged = cfg.mode != currentMode
                val brightnessChanged = cfg.brightness != currentBrightness
                currentMode = cfg.mode
                currentSensitivity = cfg.sensitivity.coerceIn(0f, 1f)
                currentBrightness = cfg.brightness.coerceIn(0.15f, 1.0f)
                currentAllowLocked = cfg.allowLocked

                if (cfg.enabled) {
                    hasConfirmedEnabledFromStore = true
                    currentEnabled = true
                    _isEnabled.value = true
                    if (modeChanged || brightnessChanged) {
                        updateNotification(currentNotificationSubtitle())
                        ShakeGlyphTileService.requestUpdate(this@ShakeGlyphService)
                    }
                    // If the user switches away from Torch Toggle while Shake torch is on, clear it safely.
                    if (modeChanged && didTurnOnTorch && cfg.mode != ShakeGlyphMode.TORCH_TOGGLE) {
                        turnOffIfOwned()
                    }
                } else if (explicitStopRequested || hasConfirmedEnabledFromStore) {
                    currentEnabled = false
                    _isEnabled.value = false
                    unregisterSensorListener()
                    cleanupShakeOutputIfOwned()
                    ShakeGlyphTileService.requestUpdate(this@ShakeGlyphService)
                    stopSelf()
                }
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!currentEnabled || event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt((x * x + y * y + z * z).toDouble()).toFloat()

        // Smooth gravity baseline so slow tilts never trigger a shake.
        gravityFiltered = gravityFiltered * 0.85f + magnitude * 0.15f
        val linearAccel = kotlin.math.abs(magnitude - gravityFiltered)

        // Sensitivity 0f -> 19.5 m/s², 1f -> 7.5 m/s².
        val threshold = MAX_SHAKE_THRESHOLD - (currentSensitivity * (MAX_SHAKE_THRESHOLD - MIN_SHAKE_THRESHOLD))
        if (linearAccel < threshold) return

        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < COOLDOWN_MS) return

        if (now - lastPeakMs <= PEAK_WINDOW_MS) {
            peakCount++
        } else {
            peakCount = 1
        }
        lastPeakMs = now

        if (peakCount >= REQUIRED_PEAKS) {
            peakCount = 0
            if (!isDeviceAllowedToTrigger()) {
                Log.d(TAG, "Shake ignored because screen is off/locked.")
                return
            }
            lastTriggerMs = now
            onShakeDetected()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun isDeviceAllowedToTrigger(): Boolean {
        if (currentAllowLocked) return true
        val interactive = runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
        val locked = runCatching { keyguardManager?.isKeyguardLocked ?: false }.getOrDefault(false)
        return interactive && !locked
    }

    private fun onShakeDetected() {
        Log.i(TAG, "Shake detected! mode=${currentMode.label}")
        performHapticClick()

        val mode = currentMode
        val bri = currentBrightness.coerceIn(0.15f, 1.0f)

        when (mode) {
            ShakeGlyphMode.TORCH_TOGGLE -> {
                if (didTurnOnTorch && app.glyphController.torchEnabled.value) {
                    turnOffIfOwned()
                } else {
                    effectJob?.cancel()
                    effectJob = null
                    app.stopActiveGenerators(clearHardware = false)
                    try {
                        if (!app.glyphController.isConnected) {
                            app.glyphController.ensureSessionOpen()
                        }
                        val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { bri }
                        didTurnOnGlyph = true
                        didTurnOnTorch = true
                        _isOutputActive.value = true
                        app.glyphController.setTorch(true)
                        app.glyphController.setChannels(full)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Failed to toggle Shake torch ON: ${t.message}")
                        didTurnOnGlyph = false
                        didTurnOnTorch = false
                        _isOutputActive.value = false
                    }
                    updateNotification(currentNotificationSubtitle())
                }
            }

            ShakeGlyphMode.PULSE_BURST -> {
                if (_isOutputActive.value && !didTurnOnTorch) {
                    turnOffIfOwned()
                    return
                }
                startPulseBurst(bri)
            }

            ShakeGlyphMode.QUICK_FLASH -> {
                if (_isOutputActive.value && !didTurnOnTorch) {
                    turnOffIfOwned()
                    return
                }
                startQuickFlash(bri)
            }
        }
    }

    private fun startPulseBurst(maxBri: Float) {
        effectJob?.cancel()
        didTurnOnTorch = false
        didTurnOnGlyph = true
        _isOutputActive.value = true
        updateNotification(currentNotificationSubtitle())

        effectJob = serviceScope.launch {
            try {
                app.stopActiveGenerators(clearHardware = false)
                val pulseDurationMs = 720L
                val totalPulses = 3
                val stepMs = 30L
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT)

                repeat(totalPulses) {
                    val startMs = System.currentTimeMillis()
                    while (isActive) {
                        val elapsed = System.currentTimeMillis() - startMs
                        if (elapsed >= pulseDurationMs) break
                        val progress = elapsed.toFloat() / pulseDurationMs.toFloat()
                        val wave = sin(progress * PI.toFloat()).coerceIn(0f, 1f) * maxBri
                        for (i in full.indices) full[i] = wave
                        pushFrameSafely(full)
                        delay(stepMs)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Pulse burst error recovered: ${t.message}")
            } finally {
                turnOffIfOwned()
            }
        }
    }

    private fun startQuickFlash(maxBri: Float) {
        effectJob?.cancel()
        didTurnOnTorch = false
        didTurnOnGlyph = true
        _isOutputActive.value = true
        updateNotification(currentNotificationSubtitle())

        effectJob = serviceScope.launch {
            try {
                app.stopActiveGenerators(clearHardware = false)
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { maxBri }
                pushFrameSafely(full)
                delay(QUICK_FLASH_DURATION_MS)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Quick flash error recovered: ${t.message}")
            } finally {
                turnOffIfOwned()
            }
        }
    }

    private fun pushFrameSafely(frame: FloatArray) {
        try {
            if (!app.glyphController.isConnected) {
                app.glyphController.ensureSessionOpen()
            }
            app.glyphController.setChannels(frame)
        } catch (t: Throwable) {
            Log.w(TAG, "Shake frame push failed safely: ${t.message}")
        }
    }

    private fun cleanupShakeOutputIfOwned() {
        effectJob?.cancel()
        effectJob = null
        turnOffIfOwned()
    }

    /**
     * Turns off the Glyph LEDs ONLY if Shake itself turned them on, and never interrupts an
     * actively blinking [RecordingIndicatorService] on Strip B (`B1–B5`).
     */
    private fun turnOffIfOwned() {
        val owned = didTurnOnGlyph
        val ownedTorch = didTurnOnTorch
        didTurnOnGlyph = false
        didTurnOnTorch = false
        _isOutputActive.value = false

        if (!owned) return

        val recBlinking = RecordingIndicatorService.isBlinking.value
        try {
            if (!app.glyphController.isConnected) {
                app.glyphController.ensureSessionOpen()
            }
            if (ownedTorch && app.glyphController.torchEnabled.value) {
                app.glyphController.setTorch(false)
            } else if (!recBlinking) {
                app.glyphController.turnOff(force = false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Safe turnOff() failed in ShakeGlyphService: ${t.message}")
        }
        updateNotification(currentNotificationSubtitle())
    }

    private fun registerSensorListener() {
        if (sensorRegistered) return
        val sm = sensorManager ?: return
        val accel = accelerometer ?: return
        try {
            sensorRegistered = sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
            Log.i(TAG, "Shake accelerometer registered=$sensorRegistered")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register shake accelerometer", t)
            sensorRegistered = false
        }
    }

    private fun unregisterSensorListener() {
        if (!sensorRegistered) return
        try {
            sensorManager?.unregisterListener(this)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to unregister shake accelerometer", t)
        } finally {
            sensorRegistered = false
            peakCount = 0
        }
    }

    private fun performHapticClick() {
        runCatching {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            val vibrator: Vibrator? = vm?.defaultVibrator
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.shake_glyph_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the Shake to Glyph accelerometer listener armed."
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundSafe(statusSubtitle: String) {
        try {
            val notification = buildNotification(statusSubtitle)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to promote ShakeGlyphService to foreground", t)
            stopSelf()
        }
    }

    private fun updateNotification(statusSubtitle: String) {
        if (!hasNotificationPermission(this)) return
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(statusSubtitle))
        }
    }

    private fun currentNotificationSubtitle(): String = when {
        _isOutputActive.value -> "Active · ${currentMode.label}"
        else -> "Armed · ${currentMode.label} (${(currentSensitivity * 100).toInt()}%)"
    }

    private fun buildNotification(subtitle: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, ShakeGlyphService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_glyph_tile)
            .setContentTitle(getString(R.string.shake_glyph_notif_title))
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private data class ShakeConfig(
        val enabled: Boolean,
        val mode: ShakeGlyphMode,
        val sensitivity: Float,
        val brightness: Float,
        val allowLocked: Boolean
    )

    companion object {
        private const val TAG = "ShakeGlyphService"
        private const val CHANNEL_ID = "shake_glyph_channel"
        private const val NOTIFICATION_ID = 3408
        const val ACTION_STOP = "com.glyphstudio.app.action.STOP_SHAKE_GLYPH"

        private const val MAX_SHAKE_THRESHOLD = 19.5f
        private const val MIN_SHAKE_THRESHOLD = 7.5f
        private const val PEAK_WINDOW_MS = 450L
        private const val REQUIRED_PEAKS = 2
        private const val COOLDOWN_MS = 1_200L
        private const val QUICK_FLASH_DURATION_MS = 3_000L

        private val _isEnabled = MutableStateFlow(false)
        val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _isOutputActive = MutableStateFlow(false)
        val isOutputActive: StateFlow<Boolean> = _isOutputActive.asStateFlow()

        fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        fun start(context: Context): Boolean {
            if (!hasNotificationPermission(context)) {
                Log.w(TAG, "POST_NOTIFICATIONS not granted; refusing to start ShakeGlyphService.")
                return false
            }
            _isEnabled.value = true
            return runCatching {
                val intent = Intent(context, ShakeGlyphService::class.java)
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure { err ->
                _isEnabled.value = false
                Log.e(TAG, "Could not start ShakeGlyphService", err)
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            _isEnabled.value = false
            runCatching {
                context.stopService(Intent(context, ShakeGlyphService::class.java))
            }
        }
    }
}
