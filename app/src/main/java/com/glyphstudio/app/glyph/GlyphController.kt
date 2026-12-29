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
 * Safe, lifecycle-aware wrapper around the official Nothing Glyph Developer Kit (`GlyphManager`,
 * `GlyphFrame`, `Common.is24111()`) built exclusively for the Nothing Phone (3a) / (3a) Pro.
 *
 * - Automatically falls back to interactive Simulator Mode when `Common.is24111()` is false
 *   or the system Glyph proxy service is unavailable.
 * - Keeps a single shared session open across tab switches; call [pause] from `Activity.onPause`
 *   to turn off active animations (unless [torchEnabled] is ON) and [destroy] from `onDestroy`.
 * - Uses [GlyphManager.setFrameColors] via [setChannels] for absolute 36-channel frame rendering
 *   and [GlyphManager.toggle] with `GlyphFrame.Builder` via [toggleChannels] for single-segment XOR toggles.
 */
class GlyphController(context: Context) {

    private val appContext = context.applicationContext
    private var glyphManager: GlyphManager? = null
    private var sessionOpen = false
    private var initialized = false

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

    val isHardwarePhone3a: Boolean
        get() = try {
            Common.is24111()
        } catch (t: Throwable) {
            Log.w(TAG, "Common.is24111() check failed; defaulting to Simulator Mode", t)
            false
        }

    private val callback = object : GlyphManager.Callback {
        override fun onServiceConnected(componentName: ComponentName?) {
            synchronized(lock) {
                try {
                    val manager = glyphManager ?: return
                    val registered = manager.register(Glyph.DEVICE_24111)
                    if (!registered) {
                        sessionOpen = false
                        _connectionState.value = GlyphConnectionState.Simulator(
                            "Glyph registration declined — enable ADB debug mode"
                        )
                        _lastError.value = "Glyph SDK register() returned false. Enable debug mode via ADB."
                        return
                    }
                    manager.openSession()
                    sessionOpen = true
                    _lastError.value = null
                    _connectionState.value = GlyphConnectionState.Connected
                    Log.i(TAG, "Glyph session opened for Phone (3a) / (3a) Pro (DEVICE_24111)")
                    // Restore Torch or latest frame immediately after connecting.
                    if (_torchEnabled.value) {
                        pushHardwareFrameLocked(FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f })
                    } else if (_frame.value.any { it > 0f }) {
                        pushHardwareFrameLocked(_frame.value)
                    }
                } catch (e: GlyphException) {
                    sessionOpen = false
                    _lastError.value = e.message
                    _connectionState.value = GlyphConnectionState.Simulator(
                        e.message ?: "GlyphException on openSession()"
                    )
                    Log.e(TAG, "Failed to open Glyph session", e)
                } catch (t: Throwable) {
                    sessionOpen = false
                    _lastError.value = t.message
                    _connectionState.value = GlyphConnectionState.Simulator(
                        t.message ?: "Glyph service unavailable"
                    )
                    Log.e(TAG, "Unexpected error in onServiceConnected", t)
                }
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
     * Binds to Nothing's Glyph system service if running on Phone (3a) / (3a) Pro.
     * Safe to call multiple times; does not reopen an already active session.
     */
    fun init() {
        synchronized(lock) {
            if (initialized) {
                ensureSessionIfConnectedLocked()
                return
            }
            if (!isHardwarePhone3a) {
                initialized = true
                _connectionState.value = GlyphConnectionState.Simulator(
                    "Running on non-Phone (3a) hardware"
                )
                return
            }
            try {
                _connectionState.value = GlyphConnectionState.Connecting
                val manager = GlyphManager.getInstance(appContext)
                glyphManager = manager
                manager.init(callback)
                initialized = true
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
    }

    /**
     * Re-opens the hardware session on resume if the service is already bound and closed.
     */
    fun resume() {
        synchronized(lock) {
            if (!initialized) {
                init()
                return
            }
            ensureSessionIfConnectedLocked()
            if (_torchEnabled.value) {
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f }
                _frame.value = full
                pushHardwareFrameLocked(full)
            }
        }
    }

    /**
     * Optional host predicate consulted by [pause] and [destroy] so background services
     * (e.g. `RecordingIndicatorService`, Torch, Quick Tile) keep the Glyph session alive
     * when `MainActivity` pauses or stops.
     */
    @Volatile
    var keepAlivePredicate: (() -> Boolean)? = null

    private fun shouldKeepSessionAlive(): Boolean {
        return _torchEnabled.value || (keepAlivePredicate?.invoke() == true)
    }

    /**
     * Called when the host Activity pauses.
     * Turns off LEDs ONLY when neither Torch nor [keepAlivePredicate] is active.
     * Does NOT close the shared session during tab switches or background recording detection.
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
                ensureSessionIfConnectedLocked()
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
                ensureSessionIfConnectedLocked()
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
     * Turns off all Glyph LEDs. If [force] is true, also clears an active Torch override.
     */
    fun turnOff(force: Boolean = true) {
        synchronized(lock) {
            if (!force && _torchEnabled.value) return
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

    private fun pushHardwareFrameLocked(normalizedFrame: FloatArray) {
        val manager = glyphManager ?: return
        if (!sessionOpen) return
        try {
            val hw = toHardwareValues(normalizedFrame, _masterBrightness.value)
            manager.setFrameColors(hw)
        } catch (e: GlyphException) {
            _lastError.value = e.message
            Log.e(TAG, "setFrameColors() GlyphException", e)
        } catch (t: Throwable) {
            _lastError.value = t.message
            Log.e(TAG, "setFrameColors() failed", t)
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

    private fun ensureSessionIfConnectedLocked() {
        val manager = glyphManager ?: return
        if (sessionOpen || !isHardwarePhone3a) return
        try {
            manager.openSession()
            sessionOpen = true
            _connectionState.value = GlyphConnectionState.Connected
        } catch (e: GlyphException) {
            // Will reconnect cleanly on callback when service finishes binding.
            Log.d(TAG, "Session not ready yet on resume: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "GlyphController"
    }
}
