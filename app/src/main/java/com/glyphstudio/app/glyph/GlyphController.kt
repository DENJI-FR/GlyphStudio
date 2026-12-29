package com.glyphstudio.app.glyph

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Connection status exposed to the UI for the status pill and hardware diagnostics.
 */
sealed interface GlyphConnectionState {
    data object Connected : GlyphConnectionState
    data object Connecting : GlyphConnectionState
    data class Simulator(val reason: String) : GlyphConnectionState

    val isHardwareConnected: Boolean
        get() = this is Connected

    val label: String
        get() = when (this) {
            Connected -> "Glyph Connected"
            Connecting -> "Connecting…"
            is Simulator -> "Simulator Mode"
        }
}

/**
 * Safe, thread-safe, Application-scoped wrapper around the official Nothing Glyph Developer Kit
 * (`GlyphManager`, `GlyphFrame`, `Common.is24111()`) built exclusively for Nothing Phone (3a) / (3a) Pro.
 *
 * - Always binds using `context.applicationContext` so switching away from `MainActivity` (e.g. to
 *   Nothing Camera) never destroys or unbinds `GlyphManager`.
 * - Automatically falls back to interactive Simulator Mode when `Common.is24111()` is false.
 * - Consults [keepAlivePredicate] in [pause] and [destroy] so active background features
 *   (Recording Indicator Service, Torch, Quick Settings Tile, Bedside, Thermal Alert) keep the
 *   session open and pulsing uninterrupted.
 * - Consults [protectBackgroundOutputPredicate] in non-forced [turnOff] calls so UI
 *   `DisposableEffect`s or transient engines never kill an active Recording Indicator blink.
 * - Uses [GlyphManager.setFrameColors] via [setChannels] for atomic 36-channel frame rendering.
 */
class GlyphController(context: Context) {

    private val appContext = context.applicationContext
    private var glyphManager: GlyphManager? = null
    @Volatile
    private var sessionOpen = false
    @Volatile
    private var initialized = false
    private var lastReconnectAttemptMs = 0L

    private val lock = Any()

    private val _connectionState = MutableStateFlow<GlyphConnectionState>(
        GlyphConnectionState.Simulator("Initializing")
    )
    val connectionState: StateFlow<GlyphConnectionState> = _connectionState.asStateFlow()

    private val _frame = MutableStateFlow(FloatArray(GlyphMapping.CHANNEL_COUNT))
    val frame: StateFlow<FloatArray> = _frame.asStateFlow()

    private val _masterBrightness = MutableStateFlow(0.85f)
    val masterBrightness: StateFlow<Float> = _masterBrightness.asStateFlow()

    private val _torchEnabled = MutableStateFlow(false)
    val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /**
     * True while a Glyph hardware session is registered and open.
     */
    val isSessionOpen: Boolean
        get() = sessionOpen

    val isHardwarePhone3a: Boolean
        get() = try {
            Common.is24111()
        } catch (t: Throwable) {
            Log.w(TAG, "Common.is24111() check failed; defaulting to Simulator Mode", t)
            false
        }

    /**
     * Host predicate consulted by [pause] and [destroy] so background services
     * (e.g. `RecordingIndicatorService`, Torch, Quick Tile) keep the Glyph session alive
     * when `MainActivity` pauses, stops, or finishes.
     */
    @Volatile
    var keepAlivePredicate: (() -> Boolean)? = null

    /**
     * Host predicate consulted by non-forced [turnOff] calls (`force = false`) so UI
     * `DisposableEffect`s and foreground engines cannot clear Strip B while
     * `RecordingIndicatorService` is actively blinking.
     */
    @Volatile
    var protectBackgroundOutputPredicate: (() -> Boolean)? = null

    private val callback = object : GlyphManager.Callback {
        override fun onServiceConnected(componentName: ComponentName?) {
            synchronized(lock) {
                registerAndOpenSessionLocked(reason = "onServiceConnected")
            }
        }

        override fun onServiceDisconnected(componentName: ComponentName?) {
            synchronized(lock) {
                try {
                    if (sessionOpen) {
                        glyphManager?.closeSession()
                    }
                } catch (e: GlyphException) {
                    Log.w(TAG, "closeSession() during disconnect failed: ${e.message}")
                } catch (t: Throwable) {
                    Log.w(TAG, "Unexpected closeSession() error on disconnect: ${t.message}")
                } finally {
                    sessionOpen = false
                    _connectionState.value = GlyphConnectionState.Simulator(
                        if (isHardwarePhone3a) "Glyph service disconnected" else "Non-Phone (3a) device"
                    )
                }
            }
        }
    }

    /**
     * Binds to Nothing's Glyph system service using `applicationContext`.
     * Safe to call from any thread or multiple times; does not disturb an already open session.
     */
    fun init() {
        synchronized(lock) {
            if (initialized && glyphManager != null) {
                if (!sessionOpen && isHardwarePhone3a) {
                    ensureSessionIfConnectedLocked(allowRebind = true)
                }
                return
            }
            if (!isHardwarePhone3a) {
                initialized = true
                _connectionState.value = GlyphConnectionState.Simulator(
                    "Running on non-Phone (3a) hardware"
                )
                return
            }
            bindManagerLocked()
        }
    }

    /**
     * Re-opens / re-registers the hardware session if disconnected (safe to call from
     * `RecordingIndicatorService` right before starting or during a background blink loop).
     */
    fun ensureSessionOpen(): Boolean {
        synchronized(lock) {
            if (!isHardwarePhone3a) return false
            if (sessionOpen && glyphManager != null) return true
            if (!initialized || glyphManager == null) {
                bindManagerLocked()
                return sessionOpen
            }
            return ensureSessionIfConnectedLocked(allowRebind = true)
        }
    }

    /**
     * Re-opens the hardware session on resume if the service is already bound and closed.
     */
    fun resume() {
        synchronized(lock) {
            if (!initialized || glyphManager == null) {
                init()
                return
            }
            ensureSessionIfConnectedLocked(allowRebind = true)
            if (_torchEnabled.value) {
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f }
                _frame.value = full
                pushHardwareFrameLocked(full)
            }
        }
    }

    private fun shouldKeepSessionAlive(): Boolean {
        return _torchEnabled.value || (keepAlivePredicate?.invoke() == true)
    }

    /**
     * Called when the host Activity pauses.
     * Turns off LEDs ONLY when neither Torch nor [keepAlivePredicate] is active.
     * Never closes the shared session during tab switches or background recording detection.
     */
    fun pause() {
        if (!shouldKeepSessionAlive()) {
            turnOff(force = false)
        }
    }

    /**
     * Releases the Glyph session and unbinds the service when the app/activity is destroyed,
     * unless Torch or [keepAlivePredicate] (such as an active Recording Indicator Service)
     * requires keeping the session open in the background.
     */
    fun destroy() {
        synchronized(lock) {
            if (shouldKeepSessionAlive()) {
                Log.i(TAG, "Keeping Glyph session open on destroy() because background keep-alive is active.")
                return
            }
            try {
                if (sessionOpen) {
                    if (!_torchEnabled.value) {
                        glyphManager?.turnOff()
                    }
                    glyphManager?.closeSession()
                }
            } catch (e: GlyphException) {
                Log.w(TAG, "Error closing Glyph session: ${e.message}")
            } catch (t: Throwable) {
                Log.w(TAG, "Unexpected error on closeSession: ${t.message}")
            } finally {
                sessionOpen = false
                try {
                    glyphManager?.unInit()
                } catch (t: Throwable) {
                    Log.w(TAG, "Error during unInit: ${t.message}")
                }
                glyphManager = null
                initialized = false
                _connectionState.value = GlyphConnectionState.Simulator("Disconnected")
            }
        }
    }

    /**
     * Absolute 36-channel frame rendering via official `GlyphManager.setFrameColors(int[])`.
     * Preferred for Editor live sync, Animator playback, Physics Lab, Audio Visualizer, and Utilities.
     */
    fun setChannels(intensities: FloatArray) {
        val snapshot = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
            if (i < intensities.size) intensities[i].coerceIn(0f, 1f) else 0f
        }
        synchronized(lock) {
            if (!sessionOpen && isHardwarePhone3a) {
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
            if (_torchEnabled.value && snapshot.any { it < 1f }) {
                _torchEnabled.value = false
            }
            _frame.value = snapshot
            pushHardwareFrameLocked(snapshot)
        }
    }

    /**
     * Single-call absolute frame rendering that illuminates ONLY the given [indices]
     * at [brightness] (`0f..1f`) while clearing all other channels, ensuring stutter-free sync
     * (e.g. `intArrayOf(31, 32, 33, 34, 35)` for Full Strip B).
     */
    fun setChannels(indices: IntArray, brightness: Float) {
        val clamped = brightness.coerceIn(0f, 1f)
        val snapshot = FloatArray(GlyphMapping.CHANNEL_COUNT)
        if (clamped > 0f) {
            for (idx in indices) {
                if (idx in 0 until GlyphMapping.CHANNEL_COUNT) {
                    snapshot[idx] = clamped
                }
            }
        }
        synchronized(lock) {
            if (!sessionOpen && isHardwarePhone3a) {
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
            if (_torchEnabled.value && snapshot.any { it < 1f }) {
                _torchEnabled.value = false
            }
            _frame.value = snapshot
            pushHardwareFrameLocked(snapshot)
        }
    }

    /**
     * XOR-toggles specific channels against the current frame state and sends them using
     * `GlyphFrame.Builder` + `GlyphManager.toggle(GlyphFrame)`.
     */
    fun toggleChannels(indices: IntArray, brightness: Float = 1f) {
        val clamped = brightness.coerceIn(0f, 1f)
        synchronized(lock) {
            _torchEnabled.value = false
            val next = _frame.value.copyOf()
            for (rawIdx in indices) {
                if (rawIdx in 0 until GlyphMapping.CHANNEL_COUNT) {
                    next[rawIdx] = if (next[rawIdx] > 0.01f) 0f else clamped
                }
            }
            _frame.value = next
            val manager = glyphManager
            if (sessionOpen && manager != null) {
                try {
                    val builder = manager.glyphFrameBuilder
                    val scale = _masterBrightness.value
                    for (i in 0 until GlyphMapping.CHANNEL_COUNT) {
                        val hw = (next[i] * scale * GlyphMapping.MAX_HARDWARE_BRIGHTNESS)
                            .roundToInt()
                            .coerceIn(0, GlyphMapping.MAX_HARDWARE_BRIGHTNESS)
                        if (hw > 0) {
                            builder.buildChannel(i, hw)
                        }
                    }
                    manager.toggle(builder.build())
                } catch (t: Throwable) {
                    _lastError.value = t.message
                    Log.e(TAG, "toggleChannels() failed", t)
                }
            }
        }
    }

    fun toggleChannel(index: Int, brightness: Float = 1f) {
        toggleChannels(intArrayOf(index), brightness)
    }

    fun setMasterBrightness(value: Float) {
        val clamped = value.coerceIn(0.05f, 1f)
        synchronized(lock) {
            _masterBrightness.value = clamped
            if (_frame.value.any { it > 0f }) {
                pushHardwareFrameLocked(_frame.value)
            }
        }
    }

    fun setTorch(enabled: Boolean) {
        synchronized(lock) {
            _torchEnabled.value = enabled
            if (enabled) {
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f }
                _frame.value = full
                pushHardwareFrameLocked(full)
            } else {
                val empty = FloatArray(GlyphMapping.CHANNEL_COUNT)
                _frame.value = empty
                turnOffHardwareLocked()
            }
        }
    }

    /**
     * Turns off all Glyph LEDs. When [force] is `false`, respects active Torch override and
     * [protectBackgroundOutputPredicate] (e.g. an actively blinking `RecordingIndicatorService`).
     */
    fun turnOff(force: Boolean = true) {
        synchronized(lock) {
            if (!force && (_torchEnabled.value || protectBackgroundOutputPredicate?.invoke() == true)) {
                return
            }
            _torchEnabled.value = false
            _frame.value = FloatArray(GlyphMapping.CHANNEL_COUNT)
            turnOffHardwareLocked()
        }
    }

    /**
     * Scales a normalized 0f..1f channel array by [masterBrightness] into 0..4000 hardware units.
     */
    fun toHardwareValues(intensities: FloatArray, masterScale: Float = _masterBrightness.value): IntArray {
        return IntArray(GlyphMapping.CHANNEL_COUNT) { i ->
            val v = if (i < intensities.size) intensities[i].coerceIn(0f, 1f) else 0f
            (v * masterScale * GlyphMapping.MAX_HARDWARE_BRIGHTNESS)
                .roundToInt()
                .coerceIn(0, GlyphMapping.MAX_HARDWARE_BRIGHTNESS)
        }
    }

    private fun bindManagerLocked() {
        try {
            _connectionState.value = GlyphConnectionState.Connecting
            val manager = GlyphManager.getInstance(appContext)
            glyphManager = manager
            manager.init(callback)
            initialized = true
            lastReconnectAttemptMs = System.currentTimeMillis()
        } catch (t: Throwable) {
            initialized = true
            glyphManager = null
            sessionOpen = false
            _lastError.value = t.message
            _connectionState.value = GlyphConnectionState.Simulator(
                "Glyph SDK init failed — previewing in Simulator"
            )
            Log.e(TAG, "GlyphManager.init() failed", t)
        }
    }

    private fun registerAndOpenSessionLocked(reason: String): Boolean {
        val manager = glyphManager ?: return false
        return try {
            val registered = manager.register(Glyph.DEVICE_24111)
            if (!registered) {
                sessionOpen = false
                _connectionState.value = GlyphConnectionState.Simulator(
                    "Glyph registration declined — enable ADB debug mode"
                )
                _lastError.value = "Glyph SDK register() returned false. Enable debug mode via ADB."
                return false
            }
            manager.openSession()
            sessionOpen = true
            _lastError.value = null
            _connectionState.value = GlyphConnectionState.Connected
            Log.i(TAG, "Glyph session opened ($reason) for Phone (3a) / (3a) Pro (DEVICE_24111)")
            if (_torchEnabled.value) {
                pushHardwareFrameLocked(FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f })
            } else if (_frame.value.any { it > 0f }) {
                pushHardwareFrameLocked(_frame.value)
            }
            true
        } catch (e: GlyphException) {
            sessionOpen = false
            _lastError.value = e.message
            _connectionState.value = GlyphConnectionState.Simulator(
                e.message ?: "GlyphException on openSession()"
            )
            Log.e(TAG, "Failed to open Glyph session ($reason)", e)
            false
        } catch (t: Throwable) {
            sessionOpen = false
            _lastError.value = t.message
            _connectionState.value = GlyphConnectionState.Simulator(
                t.message ?: "Glyph service unavailable"
            )
            Log.e(TAG, "Unexpected error opening Glyph session ($reason)", t)
            false
        }
    }

    private fun pushHardwareFrameLocked(normalizedFrame: FloatArray) {
        val manager = glyphManager ?: return
        if (!sessionOpen) return
        try {
            val hw = toHardwareValues(normalizedFrame, _masterBrightness.value)
            manager.setFrameColors(hw)
        } catch (e: GlyphException) {
            sessionOpen = false
            _lastError.value = e.message
            Log.e(TAG, "setFrameColors() GlyphException — marking session closed for reconnect", e)
        } catch (t: Throwable) {
            sessionOpen = false
            _lastError.value = t.message
            Log.e(TAG, "setFrameColors() failed — marking session closed for reconnect", t)
        }
    }

    private fun turnOffHardwareLocked() {
        val manager = glyphManager ?: return
        if (!sessionOpen) return
        try {
            manager.turnOff()
        } catch (t: Throwable) {
            Log.e(TAG, "turnOff() failed", t)
        }
    }

    private fun ensureSessionIfConnectedLocked(allowRebind: Boolean): Boolean {
        val manager = glyphManager ?: return false
        if (sessionOpen || !isHardwarePhone3a) return sessionOpen

        val now = System.currentTimeMillis()
        if (now - lastReconnectAttemptMs < RECONNECT_THROTTLE_MS) {
            return false
        }
        lastReconnectAttemptMs = now

        val opened = registerAndOpenSessionLocked(reason = "reconnect")
        if (!opened && allowRebind) {
            try {
                manager.init(callback)
            } catch (t: Throwable) {
                Log.w(TAG, "GlyphManager re-init attempt failed: ${t.message}")
            }
        }
        return opened
    }

    companion object {
        private const val TAG = "GlyphController"
        private const val RECONNECT_THROTTLE_MS = 1_200L
    }
}
