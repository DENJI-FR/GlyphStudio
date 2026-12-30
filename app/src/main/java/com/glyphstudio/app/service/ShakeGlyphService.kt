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
 * Togglable foreground service (`specialUse`) that detects deliberate phone shakes and routes
 * output exclusively through [GlyphController]'s unified priority state arbiter.
 *
 * Latch & conflict fixes:
 * - Defaults to **Toggle ON/OFF** ([ShakeGlyphMode.TORCH_TOGGLE]) with a **2.5s cooldown** and
 *   immediate detector buffer reset after every trigger so the back-swing never toggles it right back OFF.
 * - Never calls `turnOff()` on `onDestroy()` or when idle; clears `isShakeTorchOn` ONLY when the
 *   user explicitly toggles Shake OFF while `isShakeTorchOn == true`.
 * - Never fights `RecordingIndicatorService` (Priority 1 always wins on Strip B `31..35`).
 */
class ShakeGlyphService : Service(), SensorEventListener {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var sensorRegistered = false
    private var powerManager: PowerManager? = null
    private var keyguardManager: KeyguardManager? = null

    private var prefsJob: Job? = null
    private var torchStateJob: Job? = null
    private var transientEffectJob: Job? = null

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

    // Per-axis low-pass gravity estimate for responsive 3D linear acceleration shake detection.
    private var gravityInitialized = false
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = SensorManager.GRAVITY_EARTH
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
        _isOutputActive.value = app.glyphController.isShakeTorchOn.value
        observeArbiterTorchState()
        registerSensorListener()
        observeSettings()
        ShakeGlyphTileService.requestUpdate(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            explicitStopRequested = true
            currentEnabled = false
            _isEnabled.value = false
            transientEffectJob?.cancel()
            transientEffectJob = null
            unregisterSensorListener()
            clearShakeTorchOnExplicitUserOff()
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
        if (torchStateJob?.isActive != true) {
            observeArbiterTorchState()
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
        torchStateJob?.cancel()
        transientEffectJob?.cancel()
        transientEffectJob = null
        unregisterSensorListener()
        // Intentionally do NOT call turnOff() on onDestroy() unless the user explicitly toggled Shake OFF.
        if (explicitStopRequested) {
            clearShakeTorchOnExplicitUserOff()
        }
        serviceScope.cancel()
        ShakeGlyphTileService.requestUpdate(this)
        super.onDestroy()
    }

    private fun observeArbiterTorchState() {
        torchStateJob?.cancel()
        torchStateJob = serviceScope.launch {
            app.glyphController.isShakeTorchOn.collectLatest { torchOn ->
                _isOutputActive.value = torchOn || (transientEffectJob?.isActive == true)
                updateNotification(currentNotificationSubtitle())
            }
        }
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
                    if (brightnessChanged) {
                        app.glyphController.updateShakeBrightness(currentBrightness)
                    }
                    if (modeChanged || brightnessChanged) {
                        updateNotification(currentNotificationSubtitle())
                        ShakeGlyphTileService.requestUpdate(this@ShakeGlyphService)
                    }
                } else if (explicitStopRequested || hasConfirmedEnabledFromStore) {
                    explicitStopRequested = true
                    currentEnabled = false
                    _isEnabled.value = false
                    transientEffectJob?.cancel()
                    transientEffectJob = null
                    unregisterSensorListener()
                    clearShakeTorchOnExplicitUserOff()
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

        // Seed gravity on first sample so portrait/landscape holding never looks like a false spike.
        if (!gravityInitialized) {
            gravityX = x
            gravityY = y
            gravityZ = z
            gravityInitialized = true
            return
        }

        // Per-axis low-pass gravity estimate preserves lateral/chopping acceleration during reversals.
        gravityX = gravityX * GRAVITY_ALPHA + x * (1f - GRAVITY_ALPHA)
        gravityY = gravityY * GRAVITY_ALPHA + y * (1f - GRAVITY_ALPHA)
        gravityZ = gravityZ * GRAVITY_ALPHA + z * (1f - GRAVITY_ALPHA)

        val lx = x - gravityX
        val ly = y - gravityY
        val lz = z - gravityZ
        val linearAccel = sqrt((lx * lx + ly * ly + lz * lz).toDouble()).toFloat()

        val now = System.currentTimeMillis()
        // Enforce 2.5s cooldown immediately so the back-swing of the same shake never toggles back OFF.
        if (now - lastTriggerMs < COOLDOWN_MS) {
            return
        }

        // Responsive threshold curve:
        // 0% -> 12.0 m/s² (firm), 55% -> 6.9 m/s², 70% (default) -> 5.6 m/s², 100% -> 2.8 m/s² (ultra-sensitive).
        val threshold = MAX_SHAKE_THRESHOLD - (currentSensitivity * (MAX_SHAKE_THRESHOLD - MIN_SHAKE_THRESHOLD))
        if (linearAccel < threshold) return

        // Fast path: a single crisp, energetic chop/flick triggers immediately.
        val isStrongSingleFlick = linearAccel >= threshold * SINGLE_FLICK_MULTIPLIER
        if (isStrongSingleFlick) {
            resetDetectorBuffer(triggerTimeMs = now, curX = x, curY = y, curZ = z)
            if (!isDeviceAllowedToTrigger()) {
                Log.d(TAG, "Strong shake ignored (screen off/locked).")
                return
            }
            onShakeDetected()
            return
        }

        // Standard path: two distinct acceleration strokes within 750ms (ignoring consecutive same-stroke samples < 65ms).
        val gapMs = now - lastPeakMs
        if (lastPeakMs > 0L && gapMs < MIN_PEAK_GAP_MS) {
            return
        }
        if (lastPeakMs > 0L && gapMs <= PEAK_WINDOW_MS) {
            peakCount++
        } else {
            peakCount = 1
        }
        lastPeakMs = now

        if (peakCount >= REQUIRED_PEAKS) {
            resetDetectorBuffer(triggerTimeMs = now, curX = x, curY = y, curZ = z)
            if (!isDeviceAllowedToTrigger()) {
                Log.d(TAG, "Shake ignored because screen is off/locked.")
                return
            }
            onShakeDetected()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /**
     * Resets peak buffer & snaps gravity baseline to the current orientation immediately after a
     * trigger so the return swing of the same shake can never double-fire and toggle right back OFF.
     */
    private fun resetDetectorBuffer(
        triggerTimeMs: Long,
        curX: Float = 0f,
        curY: Float = 0f,
        curZ: Float = SensorManager.GRAVITY_EARTH
    ) {
        lastTriggerMs = triggerTimeMs
        lastPeakMs = 0L
        peakCount = 0
        gravityX = curX
        gravityY = curY
        gravityZ = curZ
        gravityInitialized = true
    }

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
                transientEffectJob?.cancel()
                transientEffectJob = null
                val nextOn = !app.glyphController.isShakeTorchOn.value
                if (nextOn) {
                    app.stopActiveGenerators(clearHardware = false)
                }
                app.glyphController.setShakeTorchOn(nextOn, brightness = bri)
                _isOutputActive.value = nextOn
                updateNotification(currentNotificationSubtitle())
            }

            ShakeGlyphMode.PULSE_BURST -> {
                if (transientEffectJob?.isActive == true) {
                    transientEffectJob?.cancel()
                    transientEffectJob = null
                    app.glyphController.setShakeTorchOn(false)
                    _isOutputActive.value = false
                    return
                }
                startTransientPulseBurst(bri)
            }

            ShakeGlyphMode.QUICK_FLASH -> {
                if (transientEffectJob?.isActive == true) {
                    transientEffectJob?.cancel()
                    transientEffectJob = null
                    app.glyphController.setShakeTorchOn(false)
                    _isOutputActive.value = false
                    return
                }
                startTransientQuickFlash(bri)
            }
        }
    }

    private fun startTransientPulseBurst(maxBri: Float) {
        transientEffectJob?.cancel()
        _isOutputActive.value = true
        updateNotification(currentNotificationSubtitle())

        transientEffectJob = serviceScope.launch {
            try {
                app.stopActiveGenerators(clearHardware = false)
                val pulseDurationMs = 720L
                val totalPulses = 3
                val stepMs = 30L
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT)

                repeat(totalPulses) {
                    val startMs = System.currentTimeMillis()
                    while (isActive) {
                        if (app.glyphController.isRecordingActive.value) {
                            // Yield cleanly so Priority 1 recording blink stays uncontested.
                            return@launch
                        }
                        val elapsed = System.currentTimeMillis() - startMs
                        if (elapsed >= pulseDurationMs) break
                        val progress = elapsed.toFloat() / pulseDurationMs.toFloat()
                        val wave = sin(progress * PI.toFloat()).coerceIn(0f, 1f) * maxBri
                        for (i in full.indices) full[i] = wave
                        runCatching { app.glyphController.setChannels(full) }
                        delay(stepMs)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Pulse burst error recovered: ${t.message}")
            } finally {
                _isOutputActive.value = app.glyphController.isShakeTorchOn.value
                app.glyphController.reconcileGlyphState()
                updateNotification(currentNotificationSubtitle())
            }
        }
    }

    private fun startTransientQuickFlash(maxBri: Float) {
        transientEffectJob?.cancel()
        _isOutputActive.value = true
        updateNotification(currentNotificationSubtitle())

        transientEffectJob = serviceScope.launch {
            try {
                app.stopActiveGenerators(clearHardware = false)
                if (!app.glyphController.isRecordingActive.value) {
                    runCatching {
                        app.glyphController.setChannels(FloatArray(GlyphMapping.CHANNEL_COUNT) { maxBri })
                    }
                }
                delay(QUICK_FLASH_DURATION_MS)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Quick flash error recovered: ${t.message}")
            } finally {
                _isOutputActive.value = app.glyphController.isShakeTorchOn.value
                app.glyphController.reconcileGlyphState()
                updateNotification(currentNotificationSubtitle())
            }
        }
    }

    /**
     * Releases Shake Torch strictly when the user explicitly toggles Shake OFF while
     * [GlyphController.isShakeTorchOn] is `true`. Arbiter keeps Priority 1 recording blink active.
     */
    private fun clearShakeTorchOnExplicitUserOff() {
        if (app.glyphController.isShakeTorchOn.value) {
            app.glyphController.setShakeTorchOn(false)
        }
        _isOutputActive.value = false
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
            gravityInitialized = false
            peakCount = 0
            lastPeakMs = 0L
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
        _isOutputActive.value -> "Latched ON · ${currentMode.label}"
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

        private const val GRAVITY_ALPHA = 0.80f
        private const val MAX_SHAKE_THRESHOLD = 12.0f
        private const val MIN_SHAKE_THRESHOLD = 2.8f
        private const val SINGLE_FLICK_MULTIPLIER = 1.45f
        private const val MIN_PEAK_GAP_MS = 65L
        private const val PEAK_WINDOW_MS = 750L
        private const val REQUIRED_PEAKS = 2
        private const val COOLDOWN_MS = 2_500L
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
