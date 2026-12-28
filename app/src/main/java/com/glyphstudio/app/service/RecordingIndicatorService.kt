package com.glyphstudio.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.MainActivity
import com.glyphstudio.app.R
import com.glyphstudio.app.data.RecordingBlinkStyle
import com.glyphstudio.app.data.RecordingDetectionMode
import com.glyphstudio.app.data.RecordingIndicatorDefaults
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

/**
 * Lightweight optional foreground service replicating a classic camcorder **Recording Indicator**
 * tally blink using ONLY a single selected pixel on Strip B (`B1–B5` → SDK indices `31..35`) or
 * `Full B Strip` (`-1`).
 *
 * Uses `foregroundServiceType="specialUse"` on Android 14+ so no unnecessary camera/microphone
 * runtime permission is required solely for availability callbacks.
 *
 * Priority rule: never interrupts or overwrites active Torch, Visualizer, Composer, Toys,
 * Quick Settings Tile, or other active Glyph sessions.
 */
class RecordingIndicatorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var cameraManager: CameraManager? = null
    private var audioManager: AudioManager? = null
    private var cameraCallbackRegistered = false
    private var audioCallbackRegistered = false

    private val backCameraIds = mutableSetOf<String>()
    private val unavailableBackCameras = mutableSetOf<String>()
    private var audioRecordingActive = false

    private var currentEnabled = false
    private var currentPixel = RecordingIndicatorDefaults.DEFAULT_PIXEL
    private var currentStyle = RecordingBlinkStyle.SMOOTH_PULSE
    private var currentBrightness = RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS
    private var currentMode = RecordingDetectionMode.VIDEO_ONLY

    private var blinkJob: Job? = null
    private var monitorJob: Job? = null
    private var prefsJob: Job? = null
    private var didWriteHardware = false

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            synchronized(unavailableBackCameras) {
                if (isBackCamera(cameraId)) {
                    unavailableBackCameras.add(cameraId)
                }
            }
            evaluateState()
        }

        override fun onCameraAvailable(cameraId: String) {
            synchronized(unavailableBackCameras) {
                unavailableBackCameras.remove(cameraId)
            }
            evaluateState()
        }
    }

    private val audioRecordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            audioRecordingActive = !configs.isNullOrEmpty()
            evaluateState()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        _isServiceRunning.value = true
        createNotificationChannel()
        startForegroundSafe(statusSubtitle = "Standing by")

        if (!app.glyphController.isHardwarePhone3a) {
            Log.i(TAG, "Non-Phone (3a) device detected; RecordingIndicatorService stopping.")
            stopSelf()
            return
        }

        registerDetectionCallbacks()
        observeSettings()
        startPriorityWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBlinking(clearHardware = true)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafe(statusSubtitle = currentNotificationSubtitle())
        evaluateState()
        return START_STICKY
    }

    override fun onDestroy() {
        _isServiceRunning.value = false
        _isRecordingDetected.value = false
        _isBlinking.value = false
        _isYieldingToPriority.value = false
        prefsJob?.cancel()
        monitorJob?.cancel()
        stopBlinking(clearHardware = true)
        unregisterDetectionCallbacks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeSettings() {
        prefsJob?.cancel()
        prefsJob = serviceScope.launch {
            val store = app.animationStore
            combine(
                store.recIndicatorEnabledFlow,
                store.recIndicatorPixelFlow,
                store.recIndicatorStyleFlow,
                store.recIndicatorBrightnessFlow,
                store.recIndicatorModeFlow
            ) { enabled, pixel, style, brightness, mode ->
                IndicatorConfig(enabled, pixel, style, brightness, mode)
            }.collectLatest { cfg ->
                val styleOrPixelChanged = cfg.pixel != currentPixel ||
                    cfg.style != currentStyle ||
                    cfg.brightness != currentBrightness
                currentEnabled = cfg.enabled
                currentPixel = cfg.pixel
                currentStyle = cfg.style
                currentBrightness = cfg.brightness
                currentMode = cfg.mode

                if (!cfg.enabled) {
                    stopBlinking(clearHardware = true)
                    stopSelf()
                    return@collectLatest
                }

                if (styleOrPixelChanged && blinkJob?.isActive == true) {
                    restartBlinkLoop()
                } else {
                    evaluateState()
                }
            }
        }
    }

    /**
     * Lightweight poll ensuring the indicator yields instantly when Torch, Visualizer, Composer,
     * Toys, or other foreground sessions start, and resumes once they finish if still recording.
     */
    private fun startPriorityWatcher() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            while (isActive) {
                evaluateState()
                delay(300L)
            }
        }
    }

    private fun evaluateState() {
        val backInUse = synchronized(unavailableBackCameras) { unavailableBackCameras.isNotEmpty() }
        val detected = currentEnabled && when (currentMode) {
            RecordingDetectionMode.VIDEO_ONLY -> backInUse && audioRecordingActive
            RecordingDetectionMode.CAMERA_ACTIVE -> backInUse
            RecordingDetectionMode.VIDEO_AND_VOICE -> audioRecordingActive
        }
        _isRecordingDetected.value = detected

        if (!detected) {
            _isYieldingToPriority.value = false
            if (blinkJob?.isActive == true || didWriteHardware) {
                stopBlinking(clearHardware = true)
                updateNotification(currentNotificationSubtitle())
            }
            return
        }

        // Priority rule: never interrupt or overwrite active Torch, Visualizer, Composer, etc.
        if (app.isPrioritySessionActiveForIndicator()) {
            _isYieldingToPriority.value = true
            if (blinkJob?.isActive == true) {
                stopBlinking(clearHardware = false)
                updateNotification(currentNotificationSubtitle())
            }
            return
        }

        _isYieldingToPriority.value = false
        if (blinkJob?.isActive != true) {
            app.glyphController.init()
            restartBlinkLoop()
            updateNotification(currentNotificationSubtitle())
        }
    }

    private fun restartBlinkLoop() {
        blinkJob?.cancel()
        _isBlinking.value = true
        didWriteHardware = true

        blinkJob = serviceScope.launch {
            try {
                val pixel = currentPixel
                val style = currentStyle
                val maxBri = currentBrightness.coerceIn(0.10f, 1.0f)

                when (style) {
                    RecordingBlinkStyle.SMOOTH_PULSE -> {
                        val periodMs = 1_100L
                        val stepMs = 33L
                        val startMs = System.currentTimeMillis()
                        while (isActive) {
                            if (app.isPrioritySessionActiveForIndicator()) {
                                _isYieldingToPriority.value = true
                                _isBlinking.value = false
                                didWriteHardware = false
                                return@launch
                            }
                            val elapsed = (System.currentTimeMillis() - startMs) % periodMs
                            val phase = (elapsed.toFloat() / periodMs.toFloat()) * 2f * PI.toFloat()
                            val wave = ((sin(phase - (PI.toFloat() / 2f)) + 1f) * 0.5f).coerceIn(0f, 1f)
                            pushStripBFrame(app, pixel, wave * maxBri)
                            delay(stepMs)
                        }
                    }

                    RecordingBlinkStyle.CRISP_TALLY -> {
                        while (isActive) {
                            if (app.isPrioritySessionActiveForIndicator()) {
                                _isYieldingToPriority.value = true
                                _isBlinking.value = false
                                didWriteHardware = false
                                return@launch
                            }
                            pushStripBFrame(app, pixel, maxBri)
                            delay(550L)
                            if (app.isPrioritySessionActiveForIndicator()) {
                                _isYieldingToPriority.value = true
                                _isBlinking.value = false
                                didWriteHardware = false
                                return@launch
                            }
                            pushStripBFrame(app, pixel, 0f)
                            delay(550L)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isBlinking.value = false
            }
        }
    }

    private fun stopBlinking(clearHardware: Boolean) {
        blinkJob?.cancel()
        blinkJob = null
        _isBlinking.value = false
        if (clearHardware && didWriteHardware && !app.isPrioritySessionActiveForIndicator()) {
            app.glyphController.turnOff(force = false)
        }
        didWriteHardware = false
    }

    private fun registerDetectionCallbacks() {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            cameraManager = cm
            if (cm != null) {
                backCameraIds.clear()
                runCatching {
                    cm.cameraIdList.forEach { id ->
                        val facing = cm.getCameraCharacteristics(id)
                            .get(CameraCharacteristics.LENS_FACING)
                        if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                            backCameraIds.add(id)
                        }
                    }
                }
                cm.registerAvailabilityCallback(cameraAvailabilityCallback, mainHandler)
                cameraCallbackRegistered = true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to register CameraManager.AvailabilityCallback", t)
            cameraCallbackRegistered = false
        }

        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager = am
            if (am != null) {
                am.registerAudioRecordingCallback(audioRecordingCallback, mainHandler)
                audioCallbackRegistered = true
                audioRecordingActive = runCatching {
                    am.activeRecordingConfigurations.isNotEmpty()
                }.getOrDefault(false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to register AudioManager.AudioRecordingCallback", t)
            audioCallbackRegistered = false
        }
    }

    private fun unregisterDetectionCallbacks() {
        if (cameraCallbackRegistered) {
            try {
                cameraManager?.unregisterAvailabilityCallback(cameraAvailabilityCallback)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to unregister CameraManager callback", t)
            } finally {
                cameraCallbackRegistered = false
            }
        }
        if (audioCallbackRegistered) {
            try {
                audioManager?.unregisterAudioRecordingCallback(audioRecordingCallback)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to unregister AudioManager callback", t)
            } finally {
                audioCallbackRegistered = false
            }
        }
        synchronized(unavailableBackCameras) {
            unavailableBackCameras.clear()
        }
        audioRecordingActive = false
    }

    private fun isBackCamera(cameraId: String): Boolean {
        if (backCameraIds.contains(cameraId)) return true
        return try {
            val facing = cameraManager?.getCameraCharacteristics(cameraId)
                ?.get(CameraCharacteristics.LENS_FACING)
            val isBack = facing == CameraCharacteristics.LENS_FACING_BACK
            if (isBack) backCameraIds.add(cameraId)
            isBack
        } catch (_: Throwable) {
            false
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.rec_indicator_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the rear Strip B recording tally indicator armed."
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
            Log.e(TAG, "Failed to promote RecordingIndicatorService to foreground", t)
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
        _isBlinking.value -> "Recording detected — Strip B tally active"
        _isYieldingToPriority.value -> "Recording detected — yielding to active session"
        else -> "Monitoring (${currentMode.label})"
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

        val stopIntent = Intent(this, RecordingIndicatorService::class.java).apply {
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
            .setContentTitle(getString(R.string.rec_indicator_notif_title))
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private data class IndicatorConfig(
        val enabled: Boolean,
        val pixel: Int,
        val style: RecordingBlinkStyle,
        val brightness: Float,
        val mode: RecordingDetectionMode
    )

    companion object {
        private const val TAG = "RecordingIndicatorSvc"
        private const val CHANNEL_ID = "recording_indicator_channel"
        private const val NOTIFICATION_ID = 3407
        const val ACTION_STOP = "com.glyphstudio.app.action.STOP_REC_INDICATOR"

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _isRecordingDetected = MutableStateFlow(false)
        val isRecordingDetected: StateFlow<Boolean> = _isRecordingDetected.asStateFlow()

        private val _isBlinking = MutableStateFlow(false)
        val isBlinking: StateFlow<Boolean> = _isBlinking.asStateFlow()

        private val _isYieldingToPriority = MutableStateFlow(false)
        val isYieldingToPriority: StateFlow<Boolean> = _isYieldingToPriority.asStateFlow()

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
                Log.w(TAG, "POST_NOTIFICATIONS not granted; refusing to start foreground service.")
                return false
            }
            return runCatching {
                val intent = Intent(context, RecordingIndicatorService::class.java)
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure { err ->
                Log.e(TAG, "Could not start RecordingIndicatorService", err)
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, RecordingIndicatorService::class.java))
            }
        }

        /**
         * Builds and pushes an absolute 36-channel frame illuminating ONLY the selected Strip B
         * pixel (`31..35`) or all 5 Strip B segments when [pixel] == [RecordingIndicatorDefaults.FULL_B_STRIP].
         */
        fun pushStripBFrame(app: GlyphStudioApp, pixel: Int, level: Float) {
            val clamped = level.coerceIn(0f, 1f)
            val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
            if (clamped > 0f) {
                if (pixel == RecordingIndicatorDefaults.FULL_B_STRIP) {
                    for (idx in GlyphMapping.B_RANGE) {
                        frame[idx] = clamped
                    }
                } else if (pixel in GlyphMapping.B_RANGE) {
                    frame[pixel] = clamped
                } else {
                    frame[RecordingIndicatorDefaults.DEFAULT_PIXEL] = clamped
                }
            }
            app.glyphController.setChannels(frame)
        }
    }
}
