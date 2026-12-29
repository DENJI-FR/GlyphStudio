package com.glyphstudio.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Ultra-lightweight AccessibilityService watching ONLY `TYPE_WINDOW_STATE_CHANGED` events
 * (`canRetrieveWindowContent="false"`) so GlyphStudio can detect the stock Nothing Camera app
 * (`com.nothing.camera`) even though Nothing OS suppresses `CameraManager.AvailabilityCallback`
 * for its privileged camera pipeline.
 *
 * Ignores transient system UI / volume / permission / IME overlays so the Strip B tally blink
 * never flickers when adjusting volume or dismissing dialogs.
 */
class CameraWatcherAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isServiceConnected.value = true
        Log.i(TAG, "CameraWatcherAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.trim()
        if (pkg.isNullOrEmpty() || isTransientOverlayPackage(pkg)) return

        val previous = _foregroundPackage.value
        if (pkg != previous) {
            _foregroundPackage.value = pkg
            val isStockCam = pkg == STOCK_CAMERA_PACKAGE
            _isStockCameraOpen.value = isStockCam
            Log.d(TAG, "fgPkg=$pkg stockCameraOpen=$isStockCam")
        }
    }

    override fun onInterrupt() {
        // No continuous feedback or resources to release.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _isServiceConnected.value = false
        _isStockCameraOpen.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isServiceConnected.value = false
        _isStockCameraOpen.value = false
        super.onDestroy()
    }

    private fun isTransientOverlayPackage(pkg: String): Boolean {
        if (pkg in IGNORED_PACKAGES) return true
        return IGNORED_PREFIXES.any { pkg.startsWith(it) }
    }

    companion object {
        private const val TAG = "CameraWatcherA11y"
        const val STOCK_CAMERA_PACKAGE = "com.nothing.camera"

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
