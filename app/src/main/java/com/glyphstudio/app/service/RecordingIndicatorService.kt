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
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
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

/**
 * Lightweight optional foreground service (`specialUse`) detecting active video recording for
 * both third-party apps (Snapchat, Google Lens, etc. via `CameraManager.AvailabilityCallback` +
 * `micActive`) and the stock Nothing Camera app (`com.nothing.camera` via
 * [CameraWatcherAccessibilityService] + `UsageStatsManager` fallback).
 *
 * Arbiter integration:
 * - Never owns a competing blink coroutine or calls `turnOff()` directly.
 * - Reports state strictly through [GlyphController.setRecordingActive], where **Priority 1**
 *   blinks Strip B (`B1–B5`, indices `31..35`) seamlessly — even while Shake Torch holds `0..30` lit.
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
    private val unavailableCameraIds = mutableSetOf<String>()
    private val recentEvents = ArrayDeque<String>()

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

    private var monitorJob: Job? = null
    private var activeCamPollJob: Job? = null
    private var prefsJob: Job? = null
    private var stockCamJob: Job? = null

    @Volatile
    private var explicitStopRequested = false
    @Volatile
    private var hasConfirmedEnabledFromStore = false
    @Volatile
    private var lastStockVideoDetectedMs = 0L

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            recordRawEvent("UNAVAIL: $cameraId")
            if (isExplicitFrontCamera(cameraId)) {
                Log.d(TAG, "Ignoring front camera unavailable: $cameraId")
                return
            }

            synchronized(cameraLock) {
                unavailableCameraIds.add(cameraId)
                publishActiveCamIdsLocked()
            }
            refreshMicStateFromManager()
            refreshNothingCameraForegroundState()
            startActiveCameraPoll()
            evaluateState()
        }

        override fun onCameraAvailable(cameraId: String) {
            recordRawEvent("AVAIL: $cameraId")
            val anyStillInUse = synchronized(cameraLock) {
                val physicalPrefix = "$cameraId:"
                unavailableCameraIds.remove(cameraId)
                unavailableCameraIds.removeAll { it.startsWith(physicalPrefix) }
                publishActiveCamIdsLocked()
                unavailableCameraIds.isNotEmpty()
            }
            if (!anyStillInUse && !CameraWatcherAccessibilityService.isStockCameraOpen.value && !nothingCameraForeground) {
                stopActiveCameraPoll()
                refreshMicStateFromManager()
            }
            evaluateState()
        }

        override fun onPhysicalCameraUnavailable(cameraId: String, physicalCameraId: String) {
            val key = "$cameraId:$physicalCameraId"
            recordRawEvent("PHYS UNAVAIL: $key")
            if (isExplicitFrontCamera(cameraId) || isExplicitFrontCamera(physicalCameraId)) {
                Log.d(TAG, "Ignoring front physical camera unavailable: $key")
                return
            }

            synchronized(cameraLock) {
                unavailableCameraIds.add(key)
                publishActiveCamIdsLocked()
            }
            refreshMicStateFromManager()
            refreshNothingCameraForegroundState()
            startActiveCameraPoll()
            evaluateState()
        }

        override fun onPhysicalCameraAvailable(cameraId: String, physicalCameraId: String) {
            val key = "$cameraId:$physicalCameraId"
            recordRawEvent("PHYS AVAIL: $key")
            val anyStillInUse = synchronized(cameraLock) {
                unavailableCameraIds.remove(key)
                publishActiveCamIdsLocked()
                unavailableCameraIds.isNotEmpty()
            }
            if (!anyStillInUse && !CameraWatcherAccessibilityService.isStockCameraOpen.value && !nothingCameraForeground) {
                stopActiveCameraPoll()
                refreshMicStateFromManager()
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

        app.glyphController.init()
        app.glyphController.ensureSessionOpen()
        registerDetectionCallbacks()
        observeSettings()
        observeStockCameraWatcher()
        startPriorityWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            explicitStopRequested = true
            currentEnabled = false
            _isEnabled.value = false
            lastStockVideoDetectedMs = 0L
            releaseRecordingArbiter()
            stopSelf()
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
        if (!cameraCallbackRegistered || !audioCallbackRegistered) {
            registerDetectionCallbacks()
        }
        if (prefsJob?.isActive != true) observeSettings()
        if (stockCamJob?.isActive != true) observeStockCameraWatcher()
        if (monitorJob?.isActive != true) startPriorityWatcher()
        evaluateState()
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
        lastStockVideoDetectedMs = 0L
        _isRearCameraOpen.value = false
        _isMicActive.value = false
        _isNothingCameraActive.value = false
        _isRecordingDetected.value = false
        _isYieldingToPriority.value = false
        prefsJob?.cancel()
        stockCamJob?.cancel()
        monitorJob?.cancel()
        stopActiveCameraPoll()
        releaseRecordingArbiter()
        unregisterDetectionCallbacks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeSettings() {
        prefsJob?.cancel()
        hasConfirmedEnabledFromStore = false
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
                currentPixel = cfg.pixel
                currentStyle = cfg.style
                currentBrightness = cfg.brightness
                currentMode = cfg.mode

                if (cfg.enabled) {
                    hasConfirmedEnabledFromStore = true
                    currentEnabled = true
                    _isEnabled.value = true
                } else if (explicitStopRequested || hasConfirmedEnabledFromStore) {
                    currentEnabled = false
                    _isEnabled.value = false
                    releaseRecordingArbiter()
                    stopSelf()
                    return@collectLatest
                }

                if (styleOrPixelChanged) {
                    app.glyphController.updateRecordingConfig(
                        pixel = currentPixel,
                        style = currentStyle,
                        brightness = currentBrightness
                    )
                }
                evaluateState()
            }
        }
    }

    private fun observeStockCameraWatcher() {
        stockCamJob?.cancel()
        stockCamJob = serviceScope.launch {
            combine(
                CameraWatcherAccessibilityService.isStockCameraOpen,
                CameraWatcherAccessibilityService.isStockCameraRecording
            ) { isOpen, isRecording -> isOpen to isRecording }.collectLatest { (isOpen, isRecording) ->
                if (isOpen) {
                    if (isRecording) {
                        lastStockVideoDetectedMs = System.currentTimeMillis()
                    }
                    refreshMicStateFromManager()
                    startActiveCameraPoll()
                } else {
                    lastStockVideoDetectedMs = 0L
                }
                evaluateState()
            }
        }
    }

    private fun startPriorityWatcher() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            while (isActive) {
                if (!CameraWatcherAccessibilityService.isServiceConnected.value) {
                    refreshNothingCameraForegroundState()
                }
                evaluateState()
                delay(WATCHER_INTERVAL_MS)
            }
        }
    }

    private fun startActiveCameraPoll() {
        if (activeCamPollJob?.isActive == true) return
        activeCamPollJob = serviceScope.launch {
            while (isActive) {
                val thirdPartyActive = synchronized(cameraLock) { unavailableCameraIds.isNotEmpty() }
                val stockCamActive = CameraWatcherAccessibilityService.isStockCameraOpen.value || nothingCameraForeground
                if (!thirdPartyActive && !stockCamActive) break
                val micChanged = refreshMicStateFromManager()
                if (micChanged) {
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
            var latestStateTime = -1L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        if (event.timeStamp >= latestStateTime && !event.packageName.isNullOrBlank()) {
                            latestStateTime = event.timeStamp
                            latestPkg = event.packageName
                        }
                    }

                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        if (event.packageName == latestPkg && event.timeStamp > latestStateTime) {
                            latestStateTime = event.timeStamp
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
        return changed
    }

    private fun evaluateState() {
        val now = System.currentTimeMillis()
        val thirdPartyCamActive = synchronized(cameraLock) { unavailableCameraIds.isNotEmpty() }
        val stockCamFromA11y = CameraWatcherAccessibilityService.isStockCameraOpen.value
        val stockCamRecording = CameraWatcherAccessibilityService.isStockCameraRecording.value
        val stockCamActive = stockCamFromA11y || nothingCameraForeground
        val anyCameraActive = thirdPartyCamActive || stockCamActive

        _isRearCameraOpen.value = anyCameraActive
        _isMicActive.value = audioRecordingActive
        _isNothingCameraActive.value = stockCamActive

        val resolvedFgPkg = if (CameraWatcherAccessibilityService.isServiceConnected.value) {
            CameraWatcherAccessibilityService.foregroundPackage.value
        } else {
            lastForegroundPackage ?: CameraWatcherAccessibilityService.foregroundPackage.value
        }
        _fgPkg.value = resolvedFgPkg

        if (stockCamActive && (stockCamRecording || audioRecordingActive)) {
            lastStockVideoDetectedMs = now
        } else if (!stockCamActive) {
            lastStockVideoDetectedMs = 0L
        }
        val withinStockGrace = stockCamActive &&
            lastStockVideoDetectedMs > 0L &&
            (now - lastStockVideoDetectedMs) < STOCK_RECORDING_GRACE_MS

        val thirdPartyVideoRecording = thirdPartyCamActive && audioRecordingActive
        val stockVideoRecording = stockCamActive && (stockCamRecording || audioRecordingActive || withinStockGrace)

        val detected = currentEnabled && when (currentMode) {
            RecordingDetectionMode.VIDEO_ONLY -> thirdPartyVideoRecording || stockVideoRecording
            RecordingDetectionMode.CAMERA_ACTIVE -> anyCameraActive
            RecordingDetectionMode.VIDEO_AND_VOICE -> audioRecordingActive
        }
        _isRecordingDetected.value = detected

        val yieldingToForegroundTool = detected && app.isPrioritySessionActiveForIndicator()
        _isYieldingToPriority.value = yieldingToForegroundTool

        val shouldBlink = detected && !yieldingToForegroundTool
        val prevBlinking = _isBlinking.value
        _isBlinking.value = shouldBlink

        // Delegate exclusively to GlyphController's Priority 1 arbiter (never calls turnOff directly).
        app.glyphController.setRecordingActive(
            active = shouldBlink,
            pixel = currentPixel,
            style = currentStyle,
            brightness = currentBrightness
        )

        if (prevBlinking != shouldBlink) {
            updateNotification(currentNotificationSubtitle())
        }
    }

    private fun releaseRecordingArbiter() {
        _isBlinking.value = false
        runCatching {
            app.glyphController.setRecordingActive(active = false)
        }.onFailure { err ->
            Log.w(TAG, "Failed to release recording state cleanly: ${err.message}")
        }
    }

    private fun registerDetectionCallbacks() {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            cameraManager = cm
            if (cm != null) {
                synchronized(cameraLock) {
                    unavailableCameraIds.clear()
                    publishActiveCamIdsLocked()
                }
                cm.registerAvailabilityCallback(cameraAvailabilityCallback, mainHandler)
                cameraCallbackRegistered = true
                Log.i(TAG, "Registered unfiltered CameraManager callback (idList=${runCatching { cm.cameraIdList.toList() }.getOrDefault(emptyList())})")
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
            unavailableCameraIds.clear()
            publishActiveCamIdsLocked()
        }
        audioRecordingActive = false
        nothingCameraForeground = false
        _isRearCameraOpen.value = false
        _isMicActive.value = false
        _isNothingCameraActive.value = false
    }

    private fun recordRawEvent(entry: String) {
        Log.i(TAG, "CameraEvent: $entry")
        synchronized(cameraLock) {
            recentEvents.addFirst(entry)
            while (recentEvents.size > MAX_RECENT_EVENTS) {
                recentEvents.removeLast()
            }
            _lastCameraEvent.value = recentEvents.joinToString(" · ")
        }
    }

    private fun publishActiveCamIdsLocked() {
        _activeCamIds.value = unavailableCameraIds.toSet()
    }

    private fun isExplicitFrontCamera(cameraId: String): Boolean {
        return try {
            val facing = cameraManager?.getCameraCharacteristics(cameraId)
                ?.get(CameraCharacteristics.LENS_FACING)
            facing == CameraCharacteristics.LENS_FACING_FRONT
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
        private const val WATCHER_INTERVAL_MS = 450L
        private const val ACTIVE_POLL_INTERVAL_MS = 500L
        private const val STOCK_RECORDING_GRACE_MS = 1_000L
        private const val MAX_RECENT_EVENTS = 3
        const val NOTHING_CAMERA_PACKAGE = "com.nothing.camera"
        const val ACTION_STOP = "com.glyphstudio.app.action.STOP_REC_INDICATOR"

        val FULL_B_INDICES = GlyphController.FULL_B_INDICES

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

        private val _lastCameraEvent = MutableStateFlow("NONE")
        val lastCameraEvent: StateFlow<String> = _lastCameraEvent.asStateFlow()

        private val _activeCamIds = MutableStateFlow<Set<String>>(emptySet())
        val activeCamIds: StateFlow<Set<String>> = _activeCamIds.asStateFlow()

        private val _fgPkg = MutableStateFlow("NONE")
        val fgPkg: StateFlow<String> = _fgPkg.asStateFlow()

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
         * Preview helper used by Settings pixel flash / 3-second test blink.
         */
        fun pushStripBFrame(app: GlyphStudioApp, pixel: Int, level: Float) {
            val targetIndices = if (pixel == RecordingIndicatorDefaults.FULL_B_STRIP || pixel !in GlyphMapping.B_RANGE) {
                FULL_B_INDICES
            } else {
                intArrayOf(pixel)
            }
            try {
                app.glyphController.pushPreviewStripB(targetIndices, level)
            } catch (t: Throwable) {
                Log.w(TAG, "pushStripBFrame failed safely: ${t.message}")
            }
        }
    }
}
