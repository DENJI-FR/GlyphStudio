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
 * Battery & Privacy hygiene:
 * - Processes `TYPE_WINDOW_CONTENT_CHANGED` events **ONLY** while the foreground app is
 *   `com.nothing.camera`; content events from every other app are immediately ignored.
 * - Throttles `rootInActiveWindow` node inspection to at most once every `300ms` (with a single
 *   trailing check so stopping recording turns Strip B off promptly).
 * - Never stores, logs off-device, or uploads any screen content.
 */
class CameraWatcherAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastInspectMs = 0L
    private var trailingCheckScheduled = false

    private val trailingInspectRunnable = Runnable {
        trailingCheckScheduled = false
        if (_isStockCameraOpen.value) {
            inspectStockCameraWindow()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isServiceConnected.value = true
        Log.i(TAG, "CameraWatcherAccessibilityService connected")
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

        val isStockCam = pkg == STOCK_CAMERA_PACKAGE
        _isStockCameraOpen.value = isStockCam

        if (!isStockCam) {
            mainHandler.removeCallbacks(trailingInspectRunnable)
            trailingCheckScheduled = false
            lastInspectMs = 0L
            clearRecordingSignal()
            if (pkgChanged) {
                Log.d(TAG, "fgPkg=$pkg stockCameraOpen=false")
            }
        } else {
            if (pkgChanged) {
                Log.d(TAG, "fgPkg=$pkg stockCameraOpen=true")
            }
            scheduleThrottledInspection()
        }
    }

    private fun handleWindowContentChanged(event: AccessibilityEvent) {
        // Strictly ignore content events from every app other than com.nothing.camera.
        if (!_isStockCameraOpen.value) return
        val pkg = event.packageName?.toString()?.trim()
        if (pkg != STOCK_CAMERA_PACKAGE) return
        scheduleThrottledInspection()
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
            mainHandler.postDelayed(trailingInspectRunnable, (INSPECT_THROTTLE_MS - elapsed).coerceAtLeast(50L))
        }
    }

    private fun inspectStockCameraWindow() {
        lastInspectMs = System.currentTimeMillis()
        if (!_isStockCameraOpen.value) {
            clearRecordingSignal()
            return
        }

        val root = try {
            rootInActiveWindow
        } catch (t: Throwable) {
            Log.w(TAG, "rootInActiveWindow unavailable: ${t.message}")
            null
        } ?: return

        val rootPkg = root.packageName?.toString()
        if (rootPkg != null && rootPkg != STOCK_CAMERA_PACKAGE && !isTransientOverlayPackage(rootPkg)) {
            _isStockCameraOpen.value = false
            clearRecordingSignal()
            return
        }

        val match = findRecordingSignal(root)
        if (match != null) {
            _isStockCameraRecording.value = true
            _matchedRecordingText.value = match
        } else {
            clearRecordingSignal()
        }
    }

    /**
     * Bounded DFS over visible nodes inside `com.nothing.camera` looking for:
     * 1. A visible recording timer matching `\b\d{1,2}:\d{2}\b` (ignoring idle `"00:00"`), OR
     * 2. A button/control whose `text` or `contentDescription` (case-insensitive) contains
     *    `"stop recording"`, `"pause recording"`, `"pause"`, or `"stop video"`.
     */
    private fun findRecordingSignal(root: AccessibilityNodeInfo): String? {
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0

        while (stack.isNotEmpty() && visited < MAX_NODES_PER_SCAN) {
            val (node, depth) = stack.removeLast()
            visited++

            val isVisible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            if (!isVisible) continue

            val text = runCatching { node.text?.toString()?.trim() }.getOrNull().orEmpty()
            val desc = runCatching { node.contentDescription?.toString()?.trim() }.getOrNull().orEmpty()

            if (text.isNotEmpty()) {
                val matched = matchSignalText(text)
                if (matched != null) return matched
            }
            if (desc.isNotEmpty()) {
                val matched = matchSignalText(desc)
                if (matched != null) return matched
            }

            if (depth < MAX_SCAN_DEPTH) {
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    stack.addLast(child to (depth + 1))
                }
            }
        }
        return null
    }

    private fun matchSignalText(raw: String): String? {
        val timerMatch = TIMER_REGEX.find(raw)?.value
        if (timerMatch != null && timerMatch != "00:00" && timerMatch != "0:00") {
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

    private fun clearRecordingSignal() {
        _isStockCameraRecording.value = false
        _matchedRecordingText.value = ""
    }

    override fun onInterrupt() {
        mainHandler.removeCallbacks(trailingInspectRunnable)
        trailingCheckScheduled = false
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
        mainHandler.removeCallbacks(trailingInspectRunnable)
        trailingCheckScheduled = false
        _isServiceConnected.value = false
        _isStockCameraOpen.value = false
        clearRecordingSignal()
    }

    private fun isTransientOverlayPackage(pkg: String): Boolean {
        if (pkg in IGNORED_PACKAGES) return true
        return IGNORED_PREFIXES.any { pkg.startsWith(it) }
    }

    companion object {
        private const val TAG = "CameraWatcherA11y"
        const val STOCK_CAMERA_PACKAGE = "com.nothing.camera"
        private const val INSPECT_THROTTLE_MS = 300L
        private const val MAX_SCAN_DEPTH = 12
        private const val MAX_NODES_PER_SCAN = 180
        private const val MAX_MATCH_LABEL_LEN = 40

        private val TIMER_REGEX = Regex("""\b\d{1,2}:\d{2}\b""")
        private val RECORDING_KEYWORDS = listOf(
            "stop recording",
            "pause recording",
            "stop video",
            "pause"
        )

        private val IGNORED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.nothing.systemui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.inputmethod.latin",
            "com.android.settings.intelligence"
        )

        private val IGNORED_PREFIXES = listOf(
            "com.android.inputmethod.",
            "com.samsung.android.honeyboard"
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
