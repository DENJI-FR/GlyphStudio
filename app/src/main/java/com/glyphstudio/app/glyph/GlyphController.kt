package com.glyphstudio.app.glyph

import android.content.ComponentName
import android.content.Context
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import com.glyphstudio.app.data.RecordingBlinkStyle
import com.glyphstudio.app.data.RecordingIndicatorDefaults
import com.glyphstudio.app.data.ShakeGlyphDefaults
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
 * Hardened, thread-safe, Application-scoped wrapper and **single priority-based state arbiter**
 * around the official Nothing Glyph Developer Kit (`GlyphManager`, `GlyphFrame`, `Common.is24111()`)
 * built exclusively for Nothing Phone (3a).
 *
 * Arbiter priority (single `arbiterJob` — no fighting coroutines or idle `turnOff()` calls):
 * - **Priority 1 (`isRecordingActive == true`):** Blinks Strip B (`B1–B5`, indices `31..35`, or
 *   selected pixel). If [isShakeTorchOn] is also `true`, keeps `0..30` solidly lit while blinking
 *   Strip B in the exact same atomic frame call.
 * - **Priority 2 (`!isRecordingActive && isShakeTorchOn == true`):** Keeps all `0..35` solidly lit
 *   with NO auto-off timer and NO `turnOff()` calls from idle services.
 * - **Priority 3 (`!isRecordingActive && !isShakeTorchOn`):** Cancels the arbiter loop and calls
 *   `turnOff()` once cleanly (only when the arbiter owned the hardware output).
 */
class GlyphController(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val arbiterScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var glyphManager: GlyphManager? = null
    private var arbiterJob: Job? = null

    @Volatile
    private var sessionOpen = false
    @Volatile
    private var serviceConnected = false
    @Volatile
    private var isBinding = false
    @Volatile
    private var initialized = false
    @Volatile
    private var tornDown = false

    private var lastBindAttemptMs = 0L
    private var lastReconnectAttemptMs = 0L
    private var autoReconnectAttempts = 0
    private var autoReconnectScheduled = false
    @Volatile
    private var lastSessionOpenMs = 0L
    @Volatile
    private var lastHardwarePushMs = 0L

    private val lock = Any()

    // Arbiter state & configuration
    private val _isRecordingActive = MutableStateFlow(false)
    val isRecordingActive: StateFlow<Boolean> = _isRecordingActive.asStateFlow()

    private val _isShakeTorchOn = MutableStateFlow(false)
    val isShakeTorchOn: StateFlow<Boolean> = _isShakeTorchOn.asStateFlow()

    @Volatile
    private var recordingPixel: Int = RecordingIndicatorDefaults.DEFAULT_PIXEL
    @Volatile
    private var recordingStyle: RecordingBlinkStyle = RecordingBlinkStyle.SMOOTH_PULSE
    @Volatile
    private var recordingBrightness: Float = RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS
    @Volatile
    private var shakeBrightness: Float = ShakeGlyphDefaults.DEFAULT_BRIGHTNESS
    @Volatile
    private var arbiterOwnedOutput: Boolean = false
    @Volatile
    private var activeArbiterMode: ArbiterMode = ArbiterMode.IDLE

    private val _connectionState = MutableStateFlow<GlyphConnectionState>(
        GlyphConnectionState.Simulator("Initializing")
    )
    val connectionState: StateFlow<GlyphConnectionState> = _connectionState.asStateFlow()

    private val _isConnectedFlow = MutableStateFlow(false)
    val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

    private val _frame = MutableStateFlow(FloatArray(GlyphMapping.CHANNEL_COUNT))
    val frame: StateFlow<FloatArray> = _frame.asStateFlow()

    private val _masterBrightness = MutableStateFlow(0.85f)
    val masterBrightness: StateFlow<Float> = _masterBrightness.asStateFlow()

    private val _torchEnabled = MutableStateFlow(false)
    val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val isConnected: Boolean
        get() = serviceConnected && sessionOpen && glyphManager != null

    val isSessionOpen: Boolean
        get() = sessionOpen

    val isServiceConnected: Boolean
        get() = serviceConnected

    val lastPushAgeMs: Long
        get() = if (lastHardwarePushMs == 0L) -1L else (System.currentTimeMillis() - lastHardwarePushMs).coerceAtLeast(0L)

    val isHardwarePhone3a: Boolean
        get() = try {
            Common.is24111()
        } catch (t: Throwable) {
            Log.w(TAG, "Common.is24111() check failed; defaulting to Simulator Mode", t)
            false
        }

    /**
     * Host predicate consulted by [pause] and [destroy] so background services keep the Glyph
     * session alive when `MainActivity` pauses, stops, or finishes.
     */
    @Volatile
    var keepAlivePredicate: (() -> Boolean)? = null

    /**
     * Host predicate consulted by non-forced [turnOff] calls (`force = false`) so UI
     * `DisposableEffect`s and idle engines cannot clear active background output.
     */
    @Volatile
    var protectBackgroundOutputPredicate: (() -> Boolean)? = null

    private enum class ArbiterMode {
        IDLE,
        RECORDING_ONLY,
        RECORDING_WITH_SHAKE_TORCH,
        SHAKE_TORCH_ONLY
    }

    private val autoReconnectRunnable = Runnable {
        synchronized(lock) {
            autoReconnectScheduled = false
            if (tornDown || !isHardwarePhone3a) return@synchronized
            if (isConnected) {
                autoReconnectAttempts = 0
                return@synchronized
            }

            if (serviceConnected && glyphManager != null) {
                val opened = registerAndOpenSessionLocked(reason = "autoReconnect#$autoReconnectAttempts")
                if (!opened && shouldRetryAfterRegisterFailureLocked()) {
                    scheduleAutoReconnectLocked(reason = "registerRetry")
                }
            } else {
                Log.i(TAG, "Auto-reconnect attempt #$autoReconnectAttempts: re-binding GlyphManager")
                unbindSafelyLocked()
                bindManagerLocked()
            }
        }
    }

    private val callback = object : GlyphManager.Callback {
        override fun onServiceConnected(componentName: ComponentName?) {
            val shouldReconcile: Boolean
            synchronized(lock) {
                serviceConnected = true
                isBinding = false
                tornDown = false
                val opened = registerAndOpenSessionLocked(reason = "onServiceConnected")
                if (opened) {
                    cancelAutoReconnectLocked()
                    autoReconnectAttempts = 0
                } else if (shouldRetryAfterRegisterFailureLocked()) {
                    scheduleAutoReconnectLocked(reason = "onServiceConnectedFailure")
                }
                shouldReconcile = opened && (_isRecordingActive.value || _isShakeTorchOn.value)
            }
            if (shouldReconcile) {
                reconcileGlyphState(forceRestart = true)
            }
        }

        override fun onServiceDisconnected(componentName: ComponentName?) {
            synchronized(lock) {
                serviceConnected = false
                isBinding = false
                sessionOpen = false
                _isConnectedFlow.value = false
                _connectionState.value = GlyphConnectionState.Simulator(
                    if (isHardwarePhone3a) "Glyph service disconnected — reconnecting…" else "Non-Phone (3a) device"
                )
                Log.w(TAG, "Glyph service disconnected; scheduling auto-reconnect.")
                if (isHardwarePhone3a && !tornDown) {
                    scheduleAutoReconnectLocked(
                        reason = "onServiceDisconnected",
                        initialDelayMs = AUTO_RECONNECT_BASE_MS
                    )
                }
            }
        }
    }

    // ==================== UNIFIED PRIORITY STATE ARBITER ====================

    /**
     * Updates the **Priority 1** Recording Indicator state (`B1–B5`, indices `31..35`).
     * Never calls `turnOff()` directly; delegates to [reconcileGlyphState].
     */
    fun setRecordingActive(
        active: Boolean,
        pixel: Int = recordingPixel,
        style: RecordingBlinkStyle = recordingStyle,
        brightness: Float = recordingBrightness
    ) {
        val validPixel = sanitizeStripBPixel(pixel)
        val clampedBri = brightness.coerceIn(0.10f, 1.0f)
        val configChanged = validPixel != recordingPixel ||
            style != recordingStyle ||
            clampedBri != recordingBrightness
        val activeChanged = _isRecordingActive.value != active

        recordingPixel = validPixel
        recordingStyle = style
        recordingBrightness = clampedBri
        _isRecordingActive.value = active

        if (activeChanged || (active && configChanged)) {
            reconcileGlyphState(forceRestart = active && configChanged)
        }
    }

    /**
     * Updates Strip B recording style/pixel/brightness without altering the active flag.
     */
    fun updateRecordingConfig(
        pixel: Int,
        style: RecordingBlinkStyle,
        brightness: Float
    ) {
        setRecordingActive(
            active = _isRecordingActive.value,
            pixel = pixel,
            style = style,
            brightness = brightness
        )
    }

    /**
     * Updates the **Priority 2** Shake Torch latch state (all `0..35` solidly lit with NO timer).
     * Never cancels an active Priority 1 recording blink; delegates to [reconcileGlyphState].
     */
    fun setShakeTorchOn(
        on: Boolean,
        brightness: Float = shakeBrightness
    ) {
        val clampedBri = brightness.coerceIn(0.15f, 1.0f)
        val briChanged = clampedBri != shakeBrightness
        val stateChanged = _isShakeTorchOn.value != on

        shakeBrightness = clampedBri
        _isShakeTorchOn.value = on
        _torchEnabled.value = on

        if (stateChanged || (on && briChanged)) {
            reconcileGlyphState(forceRestart = on && briChanged)
        }
    }

    /**
     * Updates Shake Torch brightness live while latched ON.
     */
    fun updateShakeBrightness(brightness: Float) {
        val clampedBri = brightness.coerceIn(0.15f, 1.0f)
        if (clampedBri == shakeBrightness) return
        shakeBrightness = clampedBri
        if (_isShakeTorchOn.value) {
            reconcileGlyphState(forceRestart = true)
        }
    }

    /**
     * Single priority-based state arbiter:
     * - **Priority 1:** `isRecordingActive == true` → blink `B1–B5` (`31..35` or chosen pixel).
     *   If `isShakeTorchOn == true`, keep `0..30` solidly lit while `31..35` blinks.
     * - **Priority 2:** Else if `isShakeTorchOn == true` → hold all `0..35` solidly lit with NO
     *   auto-off timer and NO `turnOff()` calls from idle services.
     * - **Priority 3:** Else → cancel the arbiter loop and call `turnOff()` once cleanly (only
     *   when the arbiter previously owned hardware output).
     */
    fun reconcileGlyphState(forceRestart: Boolean = false) {
        val recActive = _isRecordingActive.value
        val shakeOn = _isShakeTorchOn.value

        val targetMode = when {
            recActive && shakeOn -> ArbiterMode.RECORDING_WITH_SHAKE_TORCH
            recActive -> ArbiterMode.RECORDING_ONLY
            shakeOn -> ArbiterMode.SHAKE_TORCH_ONLY
            else -> ArbiterMode.IDLE
        }

        synchronized(lock) {
            if (!forceRestart && targetMode == activeArbiterMode) {
                if (targetMode == ArbiterMode.IDLE ||
                    targetMode == ArbiterMode.SHAKE_TORCH_ONLY ||
                    arbiterJob?.isActive == true
                ) {
                    return
                }
            }

            arbiterJob?.cancel()
            arbiterJob = null
            activeArbiterMode = targetMode

            when (targetMode) {
                ArbiterMode.RECORDING_ONLY,
                ArbiterMode.RECORDING_WITH_SHAKE_TORCH -> {
                    arbiterOwnedOutput = true
                    val includeShakeBase = (targetMode == ArbiterMode.RECORDING_WITH_SHAKE_TORCH)
                    _torchEnabled.value = includeShakeBase
                    startRecordingArbiterLoopLocked(includeShakeBase = includeShakeBase)
                }

                ArbiterMode.SHAKE_TORCH_ONLY -> {
                    arbiterOwnedOutput = true
                    _torchEnabled.value = true
                    val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { shakeBrightness }
                    _frame.value = full
                    if (isHardwarePhone3a && !isConnected) {
                        ensureSessionIfConnectedLocked(allowRebind = true)
                    }
                    pushHardwareFrameLocked(full)
                    Log.i(TAG, "Arbiter -> SHAKE_TORCH_ONLY (bri=${(shakeBrightness * 100).roundToInt()}%)")
                }

                ArbiterMode.IDLE -> {
                    val shouldClear = arbiterOwnedOutput && !_torchEnabled.value
                    arbiterOwnedOutput = false
                    if (shouldClear) {
                        _frame.value = FloatArray(GlyphMapping.CHANNEL_COUNT)
                        if (isHardwarePhone3a && !isConnected) {
                            ensureSessionIfConnectedLocked(allowRebind = true)
                        }
                        turnOffHardwareLocked()
                        Log.i(TAG, "Arbiter -> IDLE (hardware cleared cleanly)")
                    } else {
                        Log.d(TAG, "Arbiter -> IDLE (no arbiter output owned; skipping turnOff)")
                    }
                }
            }
        }
    }

    private fun startRecordingArbiterLoopLocked(includeShakeBase: Boolean) {
        val targetIndices = stripBIndicesFor(recordingPixel)
        val style = recordingStyle
        val recBri = recordingBrightness.coerceIn(0.10f, 1.0f)
        val baseBri = shakeBrightness.coerceIn(0.15f, 1.0f)
        Log.i(
            TAG,
            "Arbiter -> ${if (includeShakeBase) "RECORDING_WITH_SHAKE_TORCH" else "RECORDING_ONLY"} " +
                "(style=${style.label}, pixel=$recordingPixel)"
        )

        arbiterJob = arbiterScope.launch {
            try {
                runCatching {
                    ensureSessionOpen()
                    refreshSessionIfStale(staleAfterMs = 15_000L)
                }.onFailure { err ->
                    Log.w(TAG, "Initial arbiter session check failed: ${err.message}")
                }

                when (style) {
                    RecordingBlinkStyle.SMOOTH_PULSE -> {
                        val periodMs = 1_100L
                        val stepMs = 33L
                        val startMs = System.currentTimeMillis()
                        while (isActive && _isRecordingActive.value) {
                            val elapsed = (System.currentTimeMillis() - startMs) % periodMs
                            val phase = (elapsed.toFloat() / periodMs.toFloat()) * 2f * PI.toFloat()
                            val wave = ((sin(phase - (PI.toFloat() / 2f)) + 1f) * 0.5f).coerceIn(0f, 1f)
                            pushArbiterRecordingFrame(
                                targetIndices = targetIndices,
                                stripLevel = wave * recBri,
                                includeShakeBase = includeShakeBase,
                                baseLevel = baseBri
                            )
                            delay(stepMs)
                        }
                    }

                    RecordingBlinkStyle.CRISP_TALLY -> {
                        while (isActive && _isRecordingActive.value) {
                            pushArbiterRecordingFrame(
                                targetIndices = targetIndices,
                                stripLevel = recBri,
                                includeShakeBase = includeShakeBase,
                                baseLevel = baseBri
                            )
                            delay(550L)
                            if (!isActive || !_isRecordingActive.value) break
                            pushArbiterRecordingFrame(
                                targetIndices = targetIndices,
                                stripLevel = 0f,
                                includeShakeBase = includeShakeBase,
                                baseLevel = baseBri
                            )
                            delay(550L)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Arbiter recording loop recovered from error: ${t.message}", t)
            }
        }
    }

    private fun pushArbiterRecordingFrame(
        targetIndices: IntArray,
        stripLevel: Float,
        includeShakeBase: Boolean,
        baseLevel: Float
    ) {
        try {
            val snapshot = FloatArray(GlyphMapping.CHANNEL_COUNT) { idx ->
                if (includeShakeBase && idx in 0..30) baseLevel else 0f
            }
            if (includeShakeBase) {
                // Keep non-selected Strip B pixels lit if Shake Torch is ON and user picked a single pixel.
                for (bIdx in GlyphMapping.B_RANGE) {
                    snapshot[bIdx] = baseLevel
                }
            }
            val clampedStrip = stripLevel.coerceIn(0f, 1f)
            for (idx in targetIndices) {
                if (idx in 0 until GlyphMapping.CHANNEL_COUNT) {
                    snapshot[idx] = clampedStrip
                }
            }
            synchronized(lock) {
                if (isHardwarePhone3a && !isConnected) {
                    ensureSessionIfConnectedLocked(allowRebind = true)
                }
                _frame.value = snapshot
                pushHardwareFrameLocked(snapshot)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Arbiter frame push failed safely: ${t.message}")
        }
    }

    // ==================== LIFECYCLE & SESSION MANAGEMENT ====================

    fun init() {
        synchronized(lock) {
            tornDown = false
            if (!isHardwarePhone3a) {
                initialized = true
                serviceConnected = false
                isBinding = false
                sessionOpen = false
                _isConnectedFlow.value = false
                cancelAutoReconnectLocked()
                _connectionState.value = GlyphConnectionState.Simulator(
                    "Running on non-Phone (3a) hardware"
                )
                return
            }
            if (isConnected) {
                return
            }
            if (initialized && glyphManager != null) {
                ensureSessionIfConnectedLocked(allowRebind = true)
                return
            }
            bindManagerLocked()
        }
    }

    fun reconnect(): Boolean {
        val shouldReconcile: Boolean
        val openedNow: Boolean
        synchronized(lock) {
            tornDown = false
            if (!isHardwarePhone3a) return false
            cancelAutoReconnectLocked()
            autoReconnectAttempts = 0
            lastReconnectAttemptMs = 0L
            lastBindAttemptMs = 0L
            if (serviceConnected && glyphManager != null) {
                openedNow = registerAndOpenSessionLocked(reason = "manualReconnect")
                shouldReconcile = openedNow && (_isRecordingActive.value || _isShakeTorchOn.value)
            } else {
                unbindSafelyLocked()
                sessionOpen = false
                serviceConnected = false
                isBinding = false
                _isConnectedFlow.value = false
                bindManagerLocked()
                openedNow = sessionOpen
                shouldReconcile = false
            }
        }
        if (shouldReconcile) {
            reconcileGlyphState(forceRestart = true)
        }
        return openedNow
    }

    fun ensureSessionOpen(): Boolean {
        synchronized(lock) {
            tornDown = false
            if (!isHardwarePhone3a) return false
            if (isConnected) return true
            if (!initialized || glyphManager == null) {
                bindManagerLocked()
                return sessionOpen
            }
            return ensureSessionIfConnectedLocked(allowRebind = true)
        }
    }

    fun resume() {
        val shouldReconcile: Boolean
        synchronized(lock) {
            tornDown = false
            if (!initialized || glyphManager == null) {
                init()
                return
            }
            ensureSessionIfConnectedLocked(allowRebind = true)
            shouldReconcile = _isRecordingActive.value || _isShakeTorchOn.value
            if (!shouldReconcile && _torchEnabled.value) {
                val full = FloatArray(GlyphMapping.CHANNEL_COUNT) { 1f }
                _frame.value = full
                pushHardwareFrameLocked(full)
            }
        }
        if (shouldReconcile) {
            reconcileGlyphState(forceRestart = true)
        }
    }

    private fun shouldKeepSessionAlive(): Boolean {
        return _torchEnabled.value ||
            _isShakeTorchOn.value ||
            _isRecordingActive.value ||
            (keepAlivePredicate?.invoke() == true)
    }

    fun pause() {
        if (!shouldKeepSessionAlive()) {
            turnOff(force = false)
        }
    }

    fun destroy() {
        synchronized(lock) {
            if (shouldKeepSessionAlive()) {
                Log.i(TAG, "Keeping Glyph session open on destroy() because background keep-alive is active.")
                return
            }
            tornDown = true
            cancelAutoReconnectLocked()
            autoReconnectAttempts = 0
            arbiterJob?.cancel()
            arbiterJob = null
            activeArbiterMode = ArbiterMode.IDLE
            arbiterOwnedOutput = false
            try {
                if (sessionOpen && serviceConnected) {
                    glyphManager?.turnOff()
                    glyphManager?.closeSession()
                }
            } catch (e: GlyphException) {
                Log.w(TAG, "Error closing Glyph session: ${e.message}")
            } catch (t: Throwable) {
                Log.w(TAG, "Unexpected error on closeSession: ${t.message}")
            } finally {
                sessionOpen = false
                serviceConnected = false
                isBinding = false
                _isConnectedFlow.value = false
                unbindSafelyLocked()
                glyphManager = null
                initialized = false
                _connectionState.value = GlyphConnectionState.Simulator("Disconnected")
            }
        }
    }

    // ==================== DIRECT FRAME RENDERING (UI / ENGINES) ====================

    fun setChannels(intensities: FloatArray) {
        val snapshot = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
            if (i < intensities.size) intensities[i].coerceIn(0f, 1f) else 0f
        }
        synchronized(lock) {
            // Respect active Priority 1 recording blink by preserving Strip B while foreground draws C/A.
            if (_isRecordingActive.value || _isShakeTorchOn.value) {
                return
            }
            if (!isConnected && isHardwarePhone3a) {
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
            _frame.value = snapshot
            pushHardwareFrameLocked(snapshot)
        }
    }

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
            if (_isRecordingActive.value || _isShakeTorchOn.value) {
                return
            }
            if (!isConnected && isHardwarePhone3a) {
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
            _frame.value = snapshot
            pushHardwareFrameLocked(snapshot)
        }
    }

    fun toggleChannels(indices: IntArray, brightness: Float = 1f) {
        val clamped = brightness.coerceIn(0f, 1f)
        synchronized(lock) {
            if (_isRecordingActive.value || _isShakeTorchOn.value) {
                return
            }
            if (!isConnected && isHardwarePhone3a) {
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
            _torchEnabled.value = false
            val next = _frame.value.copyOf()
            for (rawIdx in indices) {
                if (rawIdx in 0 until GlyphMapping.CHANNEL_COUNT) {
                    next[rawIdx] = if (next[rawIdx] > 0.01f) 0f else clamped
                }
            }
            _frame.value = next
            pushHardwareFrameLocked(next)
        }
    }

    fun toggleChannel(index: Int, brightness: Float = 1f) {
        toggleChannels(intArrayOf(index), brightness)
    }

    fun setMasterBrightness(value: Float) {
        val clamped = value.coerceIn(0.05f, 1f)
        val shouldReconcile: Boolean
        synchronized(lock) {
            _masterBrightness.value = clamped
            shouldReconcile = _isRecordingActive.value || _isShakeTorchOn.value
            if (!shouldReconcile && _frame.value.any { it > 0f }) {
                if (!isConnected && isHardwarePhone3a) {
                    ensureSessionIfConnectedLocked(allowRebind = true)
                }
                pushHardwareFrameLocked(_frame.value)
            }
        }
        if (shouldReconcile) {
            reconcileGlyphState(forceRestart = true)
        }
    }

    fun setTorch(enabled: Boolean) {
        val delegateToArbiter: Boolean
        synchronized(lock) {
            _torchEnabled.value = enabled
            if (enabled) {
                _isShakeTorchOn.value = true
                delegateToArbiter = true
            } else {
                _isShakeTorchOn.value = false
                delegateToArbiter = true
            }
        }
        if (delegateToArbiter) {
            reconcileGlyphState(forceRestart = enabled)
        }
    }

    /**
     * Turns off all Glyph LEDs. When [force] is `false`, respects active Recording Indicator,
     * Shake Torch, Torch override, and [protectBackgroundOutputPredicate].
     */
    fun turnOff(force: Boolean = true) {
        synchronized(lock) {
            if (!force && (
                    _isRecordingActive.value ||
                        _isShakeTorchOn.value ||
                        _torchEnabled.value ||
                        protectBackgroundOutputPredicate?.invoke() == true
                    )
            ) {
                return
            }
            if (force) {
                _isShakeTorchOn.value = false
                _torchEnabled.value = false
                if (_isRecordingActive.value) {
                    // Forced UI "Turn Off" clears Shake/Torch but never kills an active Recording tally.
                    reconcileGlyphState(forceRestart = false)
                    return
                }
                arbiterJob?.cancel()
                arbiterJob = null
                activeArbiterMode = ArbiterMode.IDLE
                arbiterOwnedOutput = false
            }
            _frame.value = FloatArray(GlyphMapping.CHANNEL_COUNT)
            turnOffHardwareLocked()
        }
    }

    fun toHardwareValues(intensities: FloatArray, masterScale: Float = _masterBrightness.value): IntArray {
        return IntArray(GlyphMapping.CHANNEL_COUNT) { i ->
            val v = if (i < intensities.size) intensities[i].coerceIn(0f, 1f) else 0f
            (v * masterScale * GlyphMapping.MAX_HARDWARE_BRIGHTNESS)
                .roundToInt()
                .coerceIn(0, GlyphMapping.MAX_HARDWARE_BRIGHTNESS)
        }
    }

    fun refreshSessionIfStale(staleAfterMs: Long = 20_000L): Boolean {
        synchronized(lock) {
            if (!isHardwarePhone3a) return false
            if (!isConnected) {
                return ensureSessionIfConnectedLocked(allowRebind = true)
            }
            val now = System.currentTimeMillis()
            if (now - lastSessionOpenMs < staleAfterMs) {
                return true
            }
            return try {
                glyphManager?.openSession()
                lastSessionOpenMs = now
                true
            } catch (t: Throwable) {
                handleBinderFailureLocked("refreshSessionIfStale", t)
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
        }
    }

    /**
     * Pushes a short Strip B preview frame (used by the Settings "Test Blink" / pixel flash).
     * Bypasses foreground-lock only when Recording/Shake Torch aren't actively owning Strip B.
     */
    fun pushPreviewStripB(indices: IntArray, level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        val snapshot = FloatArray(GlyphMapping.CHANNEL_COUNT)
        if (clamped > 0f) {
            for (idx in indices) {
                if (idx in 0 until GlyphMapping.CHANNEL_COUNT) {
                    snapshot[idx] = clamped
                }
            }
        }
        synchronized(lock) {
            if (!isConnected && isHardwarePhone3a) {
                ensureSessionIfConnectedLocked(allowRebind = true)
            }
            _frame.value = snapshot
            pushHardwareFrameLocked(snapshot)
        }
    }

    // ==================== SDK BINDING & AUTO-RECONNECT ====================

    private fun bindManagerLocked() {
        try {
            _connectionState.value = GlyphConnectionState.Connecting
            val manager = GlyphManager.getInstance(appContext)
            glyphManager = manager
            isBinding = true
            serviceConnected = false
            sessionOpen = false
            _isConnectedFlow.value = false
            lastBindAttemptMs = System.currentTimeMillis()
            manager.init(callback)
            initialized = true
        } catch (t: Throwable) {
            initialized = true
            isBinding = false
            serviceConnected = false
            glyphManager = null
            sessionOpen = false
            _isConnectedFlow.value = false
            _lastError.value = t.message
            _connectionState.value = GlyphConnectionState.Simulator(
                "Glyph SDK init failed — previewing in Simulator"
            )
            Log.e(TAG, "GlyphManager.init() failed", t)
            if (isHardwarePhone3a && !tornDown) {
                scheduleAutoReconnectLocked(reason = "initException")
            }
        }
    }

    private fun unbindSafelyLocked() {
        val manager = glyphManager ?: return
        try {
            manager.unInit()
        } catch (t: Throwable) {
            Log.d(TAG, "Safe unInit() ignored: ${t.message}")
        }
    }

    private fun registerAndOpenSessionLocked(reason: String): Boolean {
        val manager = glyphManager ?: return false
        if (!serviceConnected) return false
        return try {
            val registered = manager.register(Glyph.DEVICE_24111)
            if (!registered) {
                sessionOpen = false
                _isConnectedFlow.value = false
                _connectionState.value = GlyphConnectionState.Simulator(
                    "Glyph registration declined — re-enable 48h ADB debug mode"
                )
                _lastError.value = "Glyph SDK register() returned false. Enable debug mode via ADB and tap Reconnect."
                return false
            }
            manager.openSession()
            sessionOpen = true
            _isConnectedFlow.value = true
            lastSessionOpenMs = System.currentTimeMillis()
            autoReconnectAttempts = 0
            cancelAutoReconnectLocked()
            _lastError.value = null
            _connectionState.value = GlyphConnectionState.Connected
            Log.i(TAG, "Glyph session opened ($reason) for Phone (3a) (DEVICE_24111)")
            if (!_isRecordingActive.value && _isShakeTorchOn.value) {
                pushHardwareFrameLocked(FloatArray(GlyphMapping.CHANNEL_COUNT) { shakeBrightness })
            } else if (!_isRecordingActive.value && _frame.value.any { it > 0f }) {
                pushHardwareFrameLocked(_frame.value)
            }
            true
        } catch (e: GlyphException) {
            handleBinderFailureLocked("openSession($reason)", e)
            _connectionState.value = GlyphConnectionState.Simulator(
                e.message ?: "GlyphException on openSession()"
            )
            false
        } catch (t: Throwable) {
            handleBinderFailureLocked("openSession($reason)", t)
            _connectionState.value = GlyphConnectionState.Simulator(
                t.message ?: "Glyph service unavailable"
            )
            false
        }
    }

    private fun pushHardwareFrameLocked(normalizedFrame: FloatArray) {
        val manager = glyphManager ?: return
        if (!sessionOpen || !serviceConnected) return
        try {
            val hw = toHardwareValues(normalizedFrame, _masterBrightness.value)
            manager.setFrameColors(hw)
            lastHardwarePushMs = System.currentTimeMillis()
        } catch (e: GlyphException) {
            handleBinderFailureLocked("setFrameColors", e)
        } catch (t: Throwable) {
            if (isDisconnectError(t)) {
                handleBinderFailureLocked("setFrameColors", t)
            } else {
                _lastError.value = t.message
                Log.e(TAG, "setFrameColors() failed (non-disconnect)", t)
            }
        }
    }

    private fun turnOffHardwareLocked() {
        val manager = glyphManager ?: return
        if (!sessionOpen || !serviceConnected) return
        try {
            manager.turnOff()
        } catch (e: GlyphException) {
            handleBinderFailureLocked("turnOff", e)
        } catch (t: Throwable) {
            if (isDisconnectError(t)) {
                handleBinderFailureLocked("turnOff", t)
            } else {
                _lastError.value = t.message
                Log.e(TAG, "turnOff() failed (non-disconnect)", t)
            }
        }
    }

    private fun handleBinderFailureLocked(op: String, error: Throwable) {
        val deadBinder = error is DeadObjectException || error is RemoteException
        sessionOpen = false
        _isConnectedFlow.value = false
        if (deadBinder) {
            serviceConnected = false
            isBinding = false
        }
        _lastError.value = error.message ?: error::class.java.simpleName
        _connectionState.value = GlyphConnectionState.Simulator(
            error.message ?: "Glyph session interrupted — reconnecting…"
        )
        Log.e(TAG, "$op failed (deadBinder=$deadBinder); scheduling auto-reconnect", error)
        if (isHardwarePhone3a && !tornDown) {
            scheduleAutoReconnectLocked(reason = op)
        }
    }

    private fun isDisconnectError(t: Throwable): Boolean {
        val msg = t.message.orEmpty()
        return t is DeadObjectException ||
            t is RemoteException ||
            msg.contains("service", ignoreCase = true) ||
            msg.contains("session", ignoreCase = true) ||
            msg.contains("connect", ignoreCase = true) ||
            msg.contains("binder", ignoreCase = true)
    }

    private fun shouldRetryAfterRegisterFailureLocked(): Boolean {
        val err = _lastError.value.orEmpty()
        return !err.contains("register() returned false", ignoreCase = true)
    }

    private fun scheduleAutoReconnectLocked(
        reason: String,
        initialDelayMs: Long? = null
    ) {
        if (tornDown || !isHardwarePhone3a) return
        if (autoReconnectScheduled) return
        if (autoReconnectAttempts >= MAX_AUTO_RECONNECT_ATTEMPTS) {
            Log.w(TAG, "Reached max auto-reconnect attempts ($MAX_AUTO_RECONNECT_ATTEMPTS) after $reason")
            return
        }

        val shift = min(autoReconnectAttempts, 4)
        val backoffMs = (AUTO_RECONNECT_BASE_MS shl shift).coerceAtMost(AUTO_RECONNECT_MAX_MS)
        val delayMs = initialDelayMs ?: backoffMs
        autoReconnectAttempts++
        autoReconnectScheduled = true
        Log.i(TAG, "Scheduling auto-reconnect #$autoReconnectAttempts in ${delayMs}ms ($reason)")
        mainHandler.removeCallbacks(autoReconnectRunnable)
        mainHandler.postDelayed(autoReconnectRunnable, delayMs)
    }

    private fun cancelAutoReconnectLocked() {
        autoReconnectScheduled = false
        mainHandler.removeCallbacks(autoReconnectRunnable)
    }

    private fun ensureSessionIfConnectedLocked(allowRebind: Boolean): Boolean {
        if (!isHardwarePhone3a) return false
        if (isConnected) return true

        val now = System.currentTimeMillis()
        if (serviceConnected && glyphManager != null) {
            if (now - lastReconnectAttemptMs < RECONNECT_THROTTLE_MS) {
                return false
            }
            lastReconnectAttemptMs = now
            return registerAndOpenSessionLocked(reason = "reconnect")
        }

        if (isBinding && now - lastBindAttemptMs < BIND_TIMEOUT_MS) {
            return false
        }

        if (!allowRebind || now - lastReconnectAttemptMs < BIND_RETRY_THROTTLE_MS) {
            return false
        }
        lastReconnectAttemptMs = now
        unbindSafelyLocked()
        bindManagerLocked()
        return sessionOpen
    }

    private fun sanitizeStripBPixel(pixel: Int): Int {
        return if (pixel == RecordingIndicatorDefaults.FULL_B_STRIP || pixel !in GlyphMapping.B_RANGE) {
            RecordingIndicatorDefaults.FULL_B_STRIP
        } else {
            pixel
        }
    }

    private fun stripBIndicesFor(pixel: Int): IntArray {
        return if (pixel == RecordingIndicatorDefaults.FULL_B_STRIP || pixel !in GlyphMapping.B_RANGE) {
            FULL_B_INDICES
        } else {
            intArrayOf(pixel)
        }
    }

    companion object {
        private const val TAG = "GlyphController"
        private const val RECONNECT_THROTTLE_MS = 1_500L
        private const val BIND_RETRY_THROTTLE_MS = 3_000L
        private const val BIND_TIMEOUT_MS = 8_000L
        private const val AUTO_RECONNECT_BASE_MS = 1_500L
        private const val AUTO_RECONNECT_MAX_MS = 24_000L
        private const val MAX_AUTO_RECONNECT_ATTEMPTS = 8

        val FULL_B_INDICES = intArrayOf(31, 32, 33, 34, 35)
    }
}
