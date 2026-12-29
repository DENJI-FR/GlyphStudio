package com.glyphstudio.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight AccessibilityService detecting when the stock Nothing Camera app
 * (`com.nothing.camera`) is open AND actively recording video.
 *
 * Reliability against single-blink dropouts:
 * - Uses **BFS** (instead of DFS) with a generous `450`-node / `18`-depth budget so the recording
 *   timer and stop/pause buttons are never starved behind deep filter/zoom carousels.
 * - Inspects both `rootInActiveWindow` and interactive `com.nothing.camera` windows so transient
 *   system overlays or floating shutters don't blind detection.
 * - Matches `text`, `contentDescription`, `stateDescription`, and recording-specific
 *   `viewIdResourceName` tokens, plus `MM:SS` / `HH:MM:SS` (ASCII or full-width/ratio colons).
 * - Applies hysteresis (`MISS_CONFIRM_MS = 1_500ms` AND `MIN_CONSECUTIVE_MISSES = 3`) before
 *   clearing `_isStockCameraRecording` while still inside `com.nothing.camera`, so digit-flip
 *   animations or brief chrome hides never kill the blink loop after a single pulse.
 * - Clears `_isStockCameraRecording` **immediately** when leaving `com.nothing.camera`.
 */
class CameraWatcherAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastInspectMs = 0L
    private var lastPositiveMatchMs = 0L
    private var consecutiveMisses = 0
    private var trailingCheckScheduled = false
    private var heartbeatRunning = false

    private val trailingInspectRunnable = Runnable {
        trailingCheckScheduled = false
        if (_isStockCameraOpen.value) {
            inspectStockCameraWindow()
        }
    }

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (!_isStockCameraOpen.value) {
                heartbeatRunning = false
                return
            }
            inspectStockCameraWindow()
            mainHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isServiceConnected.value = true
        Log.i(TAG, "CameraWatcherAccessibilityService connected")
        // Seed initial state in case Nothing Camera is already open when the watcher connects.
        runCatching {
            val pkg = rootInActiveWindow?.packageName?.toString()?.trim()
            if (!pkg.isNullOrEmpty() && !isTransientOverlayPackage(pkg)) {
                _foregroundPackage.value = pkg
                if (isStockCameraPackage(pkg)) {
                    _isStockCameraOpen.value = true
                    startHeartbeat()
                    scheduleThrottledInspection()
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> handleWindowStateChanged(event)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> handleWindowContentChanged(event)
        }
    }

    private fun handleWindowStateChanged(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()?.trim()
        if (pkg.isNullOrEmpty() || isTransientOverlayPackage(pkg)) return

        val previous = _foregroundPackage.value
        val pkgChanged = pkg != previous
        if (pkgChanged) {
            _foregroundPackage.value = pkg
        }

        val isStockCam = isStockCameraPackage(pkg)
        _isStockCameraOpen.value = isStockCam

        if (!isStockCam) {
            stopMonitoringCallbacks()
            lastInspectMs = 0L
            clearRecordingSignal()
            if (pkgChanged) {
                Log.d(TAG, "fgPkg=$pkg stockCameraOpen=false")
            }
        } else {
            if (pkgChanged) {
                Log.d(TAG, "fgPkg=$pkg stockCameraOpen=true")
            }
            startHeartbeat()
            scheduleThrottledInspection()
        }
    }

    private fun handleWindowContentChanged(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()?.trim() ?: return
        if (!isStockCameraPackage(pkg)) return
        // Auto-recover if TYPE_WINDOW_STATE_CHANGED was skipped (e.g. unlocking straight into Camera or from Recents).
        if (!_isStockCameraOpen.value) {
            val activePkg = runCatching { rootInActiveWindow?.packageName?.toString()?.trim() }.getOrNull()
            if (activePkg == null || isStockCameraPackage(activePkg)) {
                _foregroundPackage.value = pkg
                _isStockCameraOpen.value = true
                startHeartbeat()
            } else {
                return
            }
        }
        scheduleThrottledInspection()
    }

    private fun startHeartbeat() {
        if (heartbeatRunning) return
        heartbeatRunning = true
        mainHandler.removeCallbacks(heartbeatRunnable)
        mainHandler.postDelayed(heartbeatRunnable, HEARTBEAT_INTERVAL_MS)
    }

    private fun stopMonitoringCallbacks() {
        mainHandler.removeCallbacks(trailingInspectRunnable)
        mainHandler.removeCallbacks(heartbeatRunnable)
        trailingCheckScheduled = false
        heartbeatRunning = false
    }

    private fun scheduleThrottledInspection() {
        val now = System.currentTimeMillis()
        val elapsed = now - lastInspectMs
        if (elapsed >= INSPECT_THROTTLE_MS) {
            mainHandler.removeCallbacks(trailingInspectRunnable)
            trailingCheckScheduled = false
            inspectStockCameraWindow()
        } else if (!trailingCheckScheduled) {
            trailingCheckScheduled = true
            mainHandler.postDelayed(
                trailingInspectRunnable,
                (INSPECT_THROTTLE_MS - elapsed).coerceAtLeast(50L)
            )
        }
    }

    private fun inspectStockCameraWindow() {
        val now = System.currentTimeMillis()
        lastInspectMs = now
        if (!_isStockCameraOpen.value) {
            clearRecordingSignal()
            return
        }

        val roots = collectStockCameraRoots()
        if (roots.isEmpty()) {
            // Transient null window (e.g. during orientation/animation/chrome fade) — keep state steady.
            return
        }

        var match: String? = null
        for (root in roots) {
            match = findRecordingSignalBfs(root)
            if (match != null) break
        }

        if (match != null) {
            lastPositiveMatchMs = now
            consecutiveMisses = 0
            _isStockCameraRecording.value = true
            _matchedRecordingText.value = match
        } else if (_isStockCameraRecording.value) {
            consecutiveMisses++
            val silentMs = now - lastPositiveMatchMs
            // Hysteresis: avoid single-tick blink dropouts during timer animations or UI transitions.
            if (consecutiveMisses >= MIN_CONSECUTIVE_MISSES && silentMs >= MISS_CONFIRM_MS) {
                clearRecordingSignal()
            }
        }
    }

    private fun collectStockCameraRoots(): List<AccessibilityNodeInfo> {
        val results = ArrayList<AccessibilityNodeInfo>(2)
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        if (activeRoot != null) {
            val activePkg = activeRoot.packageName?.toString()?.trim()
            if (activePkg == null || isStockCameraPackage(activePkg)) {
                results.add(activeRoot)
            } else if (!isTransientOverlayPackage(activePkg)) {
                // Only close stock camera state when the active window truly belongs to another app.
                _isStockCameraOpen.value = false
                stopMonitoringCallbacks()
                clearRecordingSignal()
                return emptyList()
            }
        }

        // Fallback / supplemental check over interactive windows belonging to com.nothing.camera.
        runCatching {
            val interactive = windows ?: return@runCatching
            for (win in interactive) {
                val root = win.root ?: continue
                val pkg = root.packageName?.toString()?.trim() ?: continue
                if (isStockCameraPackage(pkg) && results.none { it == root }) {
                    results.add(root)
                }
            }
        }
        return results
    }

    /**
     * Bounded BFS over nodes inside `com.nothing.camera` looking for:
     * 1. A visible recording timer (`MM:SS` or `HH:MM:SS`, ASCII/full-width/ratio colons, ignoring `00:00`).
     * 2. A visible control whose `text`, `contentDescription`, or `stateDescription` matches
     *    stop/pause/resume recording labels.
     * 3. A visible node whose `viewIdResourceName` clearly identifies an active recording timer/pause/stop control.
     */
    private fun findRecordingSignalBfs(root: AccessibilityNodeInfo): String? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES_PER_SCAN) {
            val (node, depth) = queue.removeFirst()
            visited++

            val isVisible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            if (isVisible) {
                val text = runCatching { node.text?.toString()?.trim() }.getOrNull().orEmpty()
                if (text.isNotEmpty()) {
                    val matched = matchSignalText(text)
                    if (matched != null) return matched
                }

                val desc = runCatching { node.contentDescription?.toString()?.trim() }.getOrNull().orEmpty()
                if (desc.isNotEmpty()) {
                    val matched = matchSignalText(desc)
                    if (matched != null) return matched
                }

                val stateDesc = runCatching { node.stateDescription?.toString()?.trim() }.getOrNull().orEmpty()
                if (stateDesc.isNotEmpty()) {
                    val matched = matchSignalText(stateDesc)
                    if (matched != null) return matched
                }

                val viewId = runCatching { node.viewIdResourceName?.lowercase() }.getOrNull().orEmpty()
                if (viewId.isNotEmpty()) {
                    for (token in RECORDING_VIEW_ID_TOKENS) {
                        if (viewId.contains(token)) {
                            val label = if (text.isNotEmpty()) text else viewId.substringAfterLast('/')
                            // Ignore idle 00:00 timer views matched solely by view ID.
                            if (!isIdleTimerString(label)) {
                                return label.take(MAX_MATCH_LABEL_LEN)
                            }
                        }
                    }
                }
            }

            if (depth < MAX_SCAN_DEPTH) {
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    queue.addLast(child to (depth + 1))
                }
            }
        }
        return null
    }

    private fun matchSignalText(raw: String): String? {
        val timerMatch = TIMER_REGEX.find(raw)?.value
        if (timerMatch != null && !isIdleTimerString(timerMatch)) {
            return timerMatch.take(MAX_MATCH_LABEL_LEN)
        }
        val lower = raw.lowercase()
        for (keyword in RECORDING_KEYWORDS) {
            if (lower.contains(keyword)) {
                return raw.take(MAX_MATCH_LABEL_LEN)
            }
        }
        return null
    }

    private fun isIdleTimerString(value: String): Boolean {
        val normalized = value.trim().replace('\uFF1A', ':').replace('\u2236', ':')
        return normalized == "00:00" || normalized == "0:00" || normalized == "00:00:00" || normalized == "0:00:00"
    }

    private fun clearRecordingSignal() {
        consecutiveMisses = 0
        lastPositiveMatchMs = 0L
        _isStockCameraRecording.value = false
        _matchedRecordingText.value = ""
    }

    override fun onInterrupt() {
        stopMonitoringCallbacks()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        resetState()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        resetState()
        super.onDestroy()
    }

    private fun resetState() {
        stopMonitoringCallbacks()
        _isServiceConnected.value = false
        _isStockCameraOpen.value = false
        clearRecordingSignal()
    }

    private fun isStockCameraPackage(pkg: String): Boolean {
        return pkg == STOCK_CAMERA_PACKAGE || pkg.startsWith("$STOCK_CAMERA_PACKAGE.")
    }

    private fun isTransientOverlayPackage(pkg: String): Boolean {
        if (pkg in IGNORED_PACKAGES) return true
        return IGNORED_PREFIXES.any { pkg.startsWith(it) }
    }

    companion object {
        private const val TAG = "CameraWatcherA11y"
        const val STOCK_CAMERA_PACKAGE = "com.nothing.camera"
        private const val INSPECT_THROTTLE_MS = 300L
        private const val HEARTBEAT_INTERVAL_MS = 700L
        private const val MISS_CONFIRM_MS = 1_500L
        private const val MIN_CONSECUTIVE_MISSES = 3
        private const val MAX_SCAN_DEPTH = 18
        private const val MAX_NODES_PER_SCAN = 450
        private const val MAX_MATCH_LABEL_LEN = 40

        private val TIMER_REGEX = Regex("""\b\d{1,2}[:\uFF1A\u2236]\d{2}(?:[:\uFF1A\u2236]\d{2})?\b""")
        private val RECORDING_KEYWORDS = listOf(
            "stop recording",
            "pause recording",
            "resume recording",
            "stop video",
            "pause",
            "resume"
        )
        private val RECORDING_VIEW_ID_TOKENS = listOf(
            "recording_time",
            "record_time",
            "video_time",
            "pause_button",
            "btn_pause",
            "stop_recording",
            "rec_indicator"
        )

        private val IGNORED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.nothing.systemui",
            "com.nothing.glyph",
            "com.nothing.thirdparty",
            "com.nothing.essentialspace",
            "com.android.cameraextensions",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.inputmethod.latin",
            "com.android.settings.intelligence"
        )

        private val IGNORED_PREFIXES = listOf(
            "com.android.inputmethod.",
            "com.samsung.android.honeyboard",
            "com.nothing.glyph."
        )

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        private val _isStockCameraOpen = MutableStateFlow(false)
        val isStockCameraOpen: StateFlow<Boolean> = _isStockCameraOpen.asStateFlow()

        private val _isStockCameraRecording = MutableStateFlow(false)
        val isStockCameraRecording: StateFlow<Boolean> = _isStockCameraRecording.asStateFlow()

        private val _matchedRecordingText = MutableStateFlow("")
        val matchedRecordingText: StateFlow<String> = _matchedRecordingText.asStateFlow()

        private val _foregroundPackage = MutableStateFlow("NONE")
        val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

        fun isEnabledInSettings(context: Context): Boolean {
            return runCatching {
                val expected = ComponentName(
                    context,
                    CameraWatcherAccessibilityService::class.java
                ).flattenToString()
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return@runCatching false
                enabled.split(":").any { it.equals(expected, ignoreCase = true) }
            }.getOrDefault(false)
        }
    }
}
