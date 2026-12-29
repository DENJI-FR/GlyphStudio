package com.glyphstudio.app.service

import android.Manifest
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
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
import android.os.Process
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
 * tally blink on Strip B (`B1–B5` → SDK indices `31, 32, 33, 34, 35`) or a single pixel (`31..35`).
 *
 * Nothing Phone (3a) / Nothing Camera reliability:
 * - Tracks **ALL** rear logical camera IDs (`LENS_FACING == LENS_FACING_BACK`) AND physical
 *   sub-cameras (`onPhysicalCameraUnavailable` / `onPhysicalCameraAvailable`), ignoring front cams.
 * - Combines `AudioManager.AudioRecordingCallback`, a 500ms `activeRecordingConfigurations` poll
 *   (while a rear camera is unavailable), AND optional `UsageStatsManager` detection for the stock
 *   Nothing Camera app (`com.nothing.camera`), which may hide its audio session from third-party apps.
 * - Exposes live diagnostic StateFlows including the exact last `cameraId` that triggered
 *   `onCameraUnavailable` / `onPhysicalCameraUnavailable`, active unavailable rear IDs, and mic state.
 * - Passes all 5 Strip B indices (`intArrayOf(31, 32, 33, 34, 35)`) together in a single
 *   `GlyphController.setChannels(indices, brightness)` call on every pulse tick inside this
 *   Service's own `SupervisorJob() + Dispatchers.Default` scope.
 */
class RecordingIndicatorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var cameraManager: CameraManager? = null
    private var audioManager: AudioManager? = null
    private var usageStatsManager: UsageStatsManager? = null
    private var cameraCallbackRegistered = false
    private var audioCallbackRegistered = false

    private val cameraLock = Any()
    private val backCameraIds = mutableSetOf<String>()
    private val backPhysicalCameraIds = mutableSetOf<String>()
    private val frontCameraIds = mutableSetOf<String>()
    private val unavailableBackCameras = mutableSetOf<String>()

    @Volatile
    private var audioRecordingActive = false
    @Volatile
    private var nothingCameraForeground = false
    private var lastForegroundPackage: String? = null
    private var lastUsageQueryEndMs = 0L

    @Volatile
    private var currentEnabled = true
    @Volatile
    private var currentPixel = RecordingIndicatorDefaults.DEFAULT_PIXEL
    @Volatile
    private var currentStyle = RecordingBlinkStyle.SMOOTH_PULSE
    @Volatile
    private var currentBrightness = RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS
    @Volatile
    private var currentMode = RecordingDetectionMode.CAMERA_ACTIVE

    private var blinkJob: Job? = null
    private var monitorJob: Job? = null
    private var activeCamPollJob: Job? = null
    private var prefsJob: Job? = null
    @Volatile
    private var didWriteHardware = false

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            val facing = classifyCameraFacing(cameraId)
            _lastUnavailableCameraId.value = cameraId
            _lastCameraFacing.value = facing.label

            val addedRear = if (facing == CameraFacing.BACK) {
                synchronized(cameraLock) {
                    unavailableBackCameras.add(cameraId)
                    publishActiveBackIdsLocked()
                    true
                }
            } else {
                false
            }

            if (addedRear) {
                refreshMicStateFromManager()
                refreshNothingCameraForegroundState()
                startActiveCameraPoll()
            }
            evaluateState()
        }

        override fun onCameraAvailable(cameraId: String) {
            val anyBackStillInUse = synchronized(cameraLock) {
                val physicalPrefix = "$cameraId:"
                unavailableBackCameras.remove(cameraId)
                unavailableBackCameras.removeAll { it.startsWith(physicalPrefix) }
                publishActiveBackIdsLocked()
                unavailableBackCameras.isNotEmpty()
            }
            if (!anyBackStillInUse) {
                stopActiveCameraPoll()
                refreshMicStateFromManager()
                refreshNothingCameraForegroundState()
            }
            evaluateState()
        }

        override fun onPhysicalCameraUnavailable(cameraId: String, physicalCameraId: String) {
            val key = "$cameraId:$physicalCameraId"
            val parentFacing = classifyCameraFacing(cameraId)
            val physicalFacing = classifyCameraFacing(physicalCameraId)

            val isFront = parentFacing == CameraFacing.FRONT || physicalFacing == CameraFacing.FRONT
            val isBack = !isFront && (parentFacing == CameraFacing.BACK || physicalFacing == CameraFacing.BACK ||
                synchronized(cameraLock) { backPhysicalCameraIds.contains(physicalCameraId) })

            _lastUnavailableCameraId.value = key
            _lastCameraFacing.value = when {
                isFront -> "Front (phys)"
                isBack -> "Back (phys)"
                else -> "Unknown (phys)"
            }

            if (isBack) {
                synchronized(cameraLock) {
                    backPhysicalCameraIds.add(physicalCameraId)
                    unavailableBackCameras.add(key)
                    publishActiveBackIdsLocked()
                }
                refreshMicStateFromManager()
                refreshNothingCameraForegroundState()
                startActiveCameraPoll()
            }
            evaluateState()
        }

        override fun onPhysicalCameraAvailable(cameraId: String, physicalCameraId: String) {
            val key = "$cameraId:$physicalCameraId"
            val anyBackStillInUse = synchronized(cameraLock) {
                unavailableBackCameras.remove(key)
                publishActiveBackIdsLocked()
                unavailableBackCameras.isNotEmpty()
            }
            if (!anyBackStillInUse) {
                stopActiveCameraPoll()
                refreshMicStateFromManager()
                refreshNothingCameraForegroundState()
            }
            evaluateState()
        }
    }

    private val audioRecordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            audioRecordingActive = !configs.isNullOrEmpty()
            _isMicActive.value = audioRecordingActive
            evaluateState()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        _isServiceRunning.value = true
        _isEnabled.value = true
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        createNotificationChannel()
        startForegroundSafe(statusSubtitle = "Standing by")

        if (!app.glyphController.isHardwarePhone3a) {
            Log.i(TAG, "Non-Phone (3a) device detected; RecordingIndicatorService stopping.")
            stopSelf()
            return
        }

        // Bind and open the Application-scoped Glyph session for background pulsing.
        app.glyphController.init()
        app.glyphController.ensureSessionOpen()
        registerDetectionCallbacks()
        observeSettings()
        startPriorityWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            currentEnabled = false
            _isEnabled.value = false
            stopBlinking(clearHardware = true)
            stopSelf()
            return START_NOT_STICKY
        }
        currentEnabled = true
        _isEnabled.value = true
        startForegroundSafe(statusSubtitle = currentNotificationSubtitle())
        app.glyphController.ensureSessionOpen()
        evaluateState()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground service alive when GlyphStudio is swiped from Recents.
        if (currentEnabled && _isEnabled.value) {
            startForegroundSafe(statusSubtitle = currentNotificationSubtitle())
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        _isServiceRunning.value = false
        _isEnabled.value = false
        currentEnabled = false
        _isRearCameraOpen.value = false
        _isMicActive.value = false
        _isNothingCameraActive.value = false
        _isRecordingDetected.value = false
        _isYieldingToPriority.value = false
        _activeUnavailableBackIds.value = emptySet()
        prefsJob?.cancel()
        monitorJob?.cancel()
        stopActiveCameraPoll()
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
                _isEnabled.value = cfg.enabled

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

    /**
     * Lightweight 500ms poll active ONLY while a rear logical or physical camera is unavailable:
     * 1. Polls `activeRecordingConfigurations` (works around omitted callback events).
     * 2. Polls `UsageStatsManager` (when granted) to detect `com.nothing.camera` in foreground,
     *    since the stock Nothing Camera app may hide its audio capture from third-party apps.
     */
    private fun startActiveCameraPoll() {
        if (activeCamPollJob?.isActive == true) return
        activeCamPollJob = serviceScope.launch {
            while (isActive) {
                val backInUse = synchronized(cameraLock) { unavailableBackCameras.isNotEmpty() }
                if (!backInUse) break
                val micChanged = refreshMicStateFromManager()
                val camChanged = refreshNothingCameraForegroundState()
                if (micChanged || camChanged) {
                    evaluateState()
                }
                delay(ACTIVE_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopActiveCameraPoll() {
        activeCamPollJob?.cancel()
        activeCamPollJob = null
    }

    private fun refreshMicStateFromManager(): Boolean {
        val activeNow = runCatching {
            audioManager?.activeRecordingConfigurations?.isNotEmpty() ?: false
        }.getOrDefault(false)
        val changed = activeNow != audioRecordingActive
        audioRecordingActive = activeNow
        _isMicActive.value = activeNow
        return changed
    }

    private fun refreshNothingCameraForegroundState(): Boolean {
        if (!hasUsageAccess(this)) {
            val changed = nothingCameraForeground
            nothingCameraForeground = false
            _isNothingCameraActive.value = false
            return changed
        }

        val usm = usageStatsManager ?: return false
        val now = System.currentTimeMillis()
        val queryStart = if (lastUsageQueryEndMs in 1L until now) {
            (lastUsageQueryEndMs - 5_000L).coerceAtLeast(now - 60_000L)
        } else {
            now - 120_000L
        }

        val updatedPkg = runCatching {
            val events = usm.queryEvents(queryStart, now)
            val event = UsageEvents.Event()
            var latestPkg = lastForegroundPackage
            var latestResumedTime = -1L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        if (event.timeStamp >= latestResumedTime && !event.packageName.isNullOrBlank()) {
                            latestResumedTime = event.timeStamp
                            latestPkg = event.packageName
                        }
                    }

                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        if (event.packageName == latestPkg && event.timeStamp >= latestResumedTime) {
                            latestPkg = null
                        }
                    }
                }
            }
            latestPkg
        }.getOrDefault(lastForegroundPackage)

        lastUsageQueryEndMs = now
        lastForegroundPackage = updatedPkg
        val isNothingCam = updatedPkg == NOTHING_CAMERA_PACKAGE
        val changed = isNothingCam != nothingCameraForeground
        nothingCameraForeground = isNothingCam
        _isNothingCameraActive.value = isNothingCam
        return changed
    }

    private fun evaluateState() {
        val backInUse = synchronized(cameraLock) { unavailableBackCameras.isNotEmpty() }
        _isRearCameraOpen.value = backInUse
        _isMicActive.value = audioRecordingActive
        _isNothingCameraActive.value = nothingCameraForeground

        val detected = currentEnabled && when (currentMode) {
            RecordingDetectionMode.VIDEO_ONLY -> backInUse && (audioRecordingActive || nothingCameraForeground)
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
            app.glyphController.ensureSessionOpen()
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
                // Ensure the Nothing Glyph session is registered & open on this Service's scope.
                app.glyphController.ensureSessionOpen()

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
                            if (!app.glyphController.isSessionOpen) {
                                app.glyphController.ensureSessionOpen()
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
                            if (!app.glyphController.isSessionOpen) {
                                app.glyphController.ensureSessionOpen()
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
        // Clear _isBlinking first so GlyphController.turnOff(force = false) is permitted.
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
                synchronized(cameraLock) {
                    backCameraIds.clear()
                    backPhysicalCameraIds.clear()
                    frontCameraIds.clear()
                    unavailableBackCameras.clear()

                    runCatching {
                        cm.cameraIdList.forEach { logicalId ->
                            val chars = runCatching { cm.getCameraCharacteristics(logicalId) }.getOrNull()
                            val facing = chars?.get(CameraCharacteristics.LENS_FACING)
                            when (facing) {
                                CameraCharacteristics.LENS_FACING_BACK -> {
                                    backCameraIds.add(logicalId)
                                    chars.physicalCameraIds.forEach { physId ->
                                        val physFacing = runCatching {
                                            cm.getCameraCharacteristics(physId).get(CameraCharacteristics.LENS_FACING)
                                        }.getOrNull()
                                        if (physFacing == CameraCharacteristics.LENS_FACING_FRONT) {
                                            frontCameraIds.add(physId)
                                        } else {
                                            backPhysicalCameraIds.add(physId)
                                        }
                                    }
                                }

                                CameraCharacteristics.LENS_FACING_FRONT -> {
                                    frontCameraIds.add(logicalId)
                                    chars.physicalCameraIds.forEach { physId -> frontCameraIds.add(physId) }
                                }
                            }
                        }
                    }
                    publishActiveBackIdsLocked()
                }
                cm.registerAvailabilityCallback(cameraAvailabilityCallback, mainHandler)
                cameraCallbackRegistered = true
                Log.i(TAG, "Registered CameraManager callback. Back logical=$backCameraIds, physical=$backPhysicalCameraIds, front=$frontCameraIds")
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
                refreshMicStateFromManager()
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
        synchronized(cameraLock) {
            unavailableBackCameras.clear()
            publishActiveBackIdsLocked()
        }
        audioRecordingActive = false
        nothingCameraForeground = false
        _isRearCameraOpen.value = false
        _isMicActive.value = false
        _isNothingCameraActive.value = false
    }

    private fun publishActiveBackIdsLocked() {
        _activeUnavailableBackIds.value = unavailableBackCameras.toSet()
    }

    private fun classifyCameraFacing(cameraId: String): CameraFacing {
        synchronized(cameraLock) {
            if (backCameraIds.contains(cameraId) || backPhysicalCameraIds.contains(cameraId)) {
                return CameraFacing.BACK
            }
            if (frontCameraIds.contains(cameraId)) {
                return CameraFacing.FRONT
            }
        }
        return try {
            val facing = cameraManager?.getCameraCharacteristics(cameraId)
                ?.get(CameraCharacteristics.LENS_FACING)
            when (facing) {
                CameraCharacteristics.LENS_FACING_BACK -> {
                    synchronized(cameraLock) { backCameraIds.add(cameraId) }
                    CameraFacing.BACK
                }

                CameraCharacteristics.LENS_FACING_FRONT -> {
                    synchronized(cameraLock) { frontCameraIds.add(cameraId) }
                    CameraFacing.FRONT
                }

                CameraCharacteristics.LENS_FACING_EXTERNAL -> CameraFacing.EXTERNAL
                else -> CameraFacing.UNKNOWN
            }
        } catch (_: Throwable) {
            CameraFacing.UNKNOWN
        }
    }

    private enum class CameraFacing(val label: String) {
        BACK("Back"),
        FRONT("Front"),
        EXTERNAL("External"),
        UNKNOWN("Unknown")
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
        private const val ACTIVE_POLL_INTERVAL_MS = 500L
        const val NOTHING_CAMERA_PACKAGE = "com.nothing.camera"
        const val ACTION_STOP = "com.glyphstudio.app.action.STOP_REC_INDICATOR"

        val FULL_B_INDICES = intArrayOf(31, 32, 33, 34, 35)

        private val _isEnabled = MutableStateFlow(false)
        val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _isRearCameraOpen = MutableStateFlow(false)
        val isRearCameraOpen: StateFlow<Boolean> = _isRearCameraOpen.asStateFlow()

        private val _isMicActive = MutableStateFlow(false)
        val isMicActive: StateFlow<Boolean> = _isMicActive.asStateFlow()

        private val _isNothingCameraActive = MutableStateFlow(false)
        val isNothingCameraActive: StateFlow<Boolean> = _isNothingCameraActive.asStateFlow()

        private val _isRecordingDetected = MutableStateFlow(false)
        val isRecordingDetected: StateFlow<Boolean> = _isRecordingDetected.asStateFlow()

        private val _isBlinking = MutableStateFlow(false)
        val isBlinking: StateFlow<Boolean> = _isBlinking.asStateFlow()

        private val _isYieldingToPriority = MutableStateFlow(false)
        val isYieldingToPriority: StateFlow<Boolean> = _isYieldingToPriority.asStateFlow()

        private val _lastUnavailableCameraId = MutableStateFlow<String?>(null)
        val lastUnavailableCameraId: StateFlow<String?> = _lastUnavailableCameraId.asStateFlow()

        private val _lastCameraFacing = MutableStateFlow("None")
        val lastCameraFacing: StateFlow<String> = _lastCameraFacing.asStateFlow()

        private val _activeUnavailableBackIds = MutableStateFlow<Set<String>>(emptySet())
        val activeUnavailableBackIds: StateFlow<Set<String>> = _activeUnavailableBackIds.asStateFlow()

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

        fun hasUsageAccess(context: Context): Boolean {
            return runCatching {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                    ?: return@runCatching false
                val mode = appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
                mode == AppOpsManager.MODE_ALLOWED
            }.getOrDefault(false)
        }

        fun start(context: Context): Boolean {
            if (!hasNotificationPermission(context)) {
                Log.w(TAG, "POST_NOTIFICATIONS not granted; refusing to start foreground service.")
                return false
            }
            _isEnabled.value = true
            return runCatching {
                val intent = Intent(context, RecordingIndicatorService::class.java)
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure { err ->
                _isEnabled.value = false
                Log.e(TAG, "Could not start RecordingIndicatorService", err)
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            _isEnabled.value = false
            runCatching {
                context.stopService(Intent(context, RecordingIndicatorService::class.java))
            }
        }

        /**
         * Passes either a single Strip B pixel (`31..35`) or all 5 Strip B indices
         * (`intArrayOf(31, 32, 33, 34, 35)`) together in a single `setChannels` call so the
         * entire diagonal strip fades or blinks in perfect sync with zero stutter.
         */
        fun pushStripBFrame(app: GlyphStudioApp, pixel: Int, level: Float) {
            val targetIndices = if (pixel == RecordingIndicatorDefaults.FULL_B_STRIP || pixel !in GlyphMapping.B_RANGE) {
                FULL_B_INDICES
            } else {
                intArrayOf(pixel)
            }
            app.glyphController.setChannels(targetIndices, level)
        }
    }
}
