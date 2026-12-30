package com.glyphstudio.app.data

import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Single 36-channel frame storing normalized per-segment brightness (0f..1f).
 */
@Serializable
data class GlyphFrameData(
    val id: String = UUID.randomUUID().toString(),
    val channels: List<Float> = List(GlyphMapping.CHANNEL_COUNT) { 0f }
) {
    fun toFloatArray(): FloatArray = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
        if (i < channels.size) channels[i].coerceIn(0f, 1f) else 0f
    }

    companion object {
        fun fromFloatArray(values: FloatArray, id: String = UUID.randomUUID().toString()): GlyphFrameData =
            GlyphFrameData(
                id = id,
                channels = List(GlyphMapping.CHANNEL_COUNT) { i ->
                    if (i < values.size) values[i].coerceIn(0f, 1f) else 0f
                }
            )

        fun empty(): GlyphFrameData = GlyphFrameData()
    }
}

/**
 * Multi-frame animation sequence persisted in DataStore and exportable as JSON.
 */
@Serializable
data class GlyphAnimation(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val frames: List<GlyphFrameData>,
    val frameDurationMs: Int = 120,
    val loop: Boolean = true,
    val pingPong: Boolean = false,
    val isBuiltIn: Boolean = false
) {
    fun normalized(): GlyphAnimation = copy(
        frameDurationMs = frameDurationMs.coerceIn(40, 1000),
        frames = if (frames.isEmpty()) listOf(GlyphFrameData.empty()) else frames
    )
}

/**
 * Saved static 36-segment pattern from the Editor.
 */
@Serializable
data class GlyphStaticDesign(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val frame: GlyphFrameData
)

/**
 * Portable JSON envelope for Import / Export sharing.
 */
@Serializable
data class GlyphExportBundle(
    val schemaVersion: Int = 1,
    val device: String = "24111",
    val animations: List<GlyphAnimation> = emptyList(),
    val staticDesigns: List<GlyphStaticDesign> = emptyList()
)

/**
 * Editor drawing tool modes.
 */
enum class EditorTool(val label: String) {
    PAINT("Paint"),
    ERASE("Erase"),
    FILL_ARC("Fill Arc")
}

/**
 * Sensor-driven Physics Lab simulation modes.
 */
enum class PhysicsMode(val label: String, val subtitle: String) {
    GRAVITY_ROLL("Gravity Roll", "Single bright bead rolls down the tilt vector"),
    FLUID_SLOSH("Fluid Slosh", "Liquid wave pools at the lowest arc"),
    SAND_DROP("Sand Drop", "Particles trickle and pile toward gravity"),
    PINBALL("Pinball", "High-energy ball bouncing with trail sparks"),
    MAGNET("Magnet", "Attracted/snapped clusters pulse with tilt angle"),
    ZERO_G("Zero-G", "Weightless drifting orbs with smooth inertia")
}

/**
 * Single live-recorded Glyph hit inside a ringtone/audio [ComposerSequence].
 * Stores exact press timestamp, hold duration, channel index (`0..35`), and brightness (`0f..1f`).
 */
@Serializable
data class ComposerHit(
    val id: String = UUID.randomUUID().toString(),
    val channelIndex: Int,
    val startMs: Long,
    val durationMs: Long,
    val brightness: Float = 1f
) {
    val endMs: Long
        get() = startMs + durationMs.coerceAtLeast(1L)
}

/**
 * Audio-synced tap/drag-recorded Glyph sequence persisted in DataStore and exportable as JSON.
 */
@Serializable
data class ComposerSequence(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val audioUri: String? = null,
    val audioName: String = "No Audio Loaded",
    val durationMs: Long = 10_000L,
    val hits: List<ComposerHit> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun normalized(): ComposerSequence = copy(
        durationMs = durationMs.coerceAtLeast(1_000L),
        hits = hits
            .filter { it.channelIndex in 0 until GlyphMapping.CHANNEL_COUNT }
            .map {
                it.copy(
                    startMs = it.startMs.coerceAtLeast(0L),
                    durationMs = it.durationMs.coerceAtLeast(30L),
                    brightness = it.brightness.coerceIn(0.05f, 1f)
                )
            }
            .sortedBy { it.startMs }
    )
}

/**
 * Shareable JSON wrapper for ringtone/audio Composer sequences.
 */
@Serializable
data class ComposerExportBundle(
    val schemaVersion: Int = 1,
    val device: String = "24111",
    val sequences: List<ComposerSequence> = emptyList()
)

/**
 * Interactive hardware mini-apps inside the Glyph Toys carousel deck.
 */
enum class GlyphToyType(
    val title: String,
    val shortLabel: String,
    val subtitle: String,
    val actionLabel: String?,
    val usesSensor: Boolean
) {
    MAGIC_8_BALL(
        title = "Magic 8-Ball",
        shortLabel = "8-Ball",
        subtitle = "Shake for Yes, No, or Maybe",
        actionLabel = "Shake",
        usesSensor = true
    ),
    SPIN_ROULETTE(
        title = "Spin the Bottle",
        shortLabel = "Spin",
        subtitle = "Tap or shake to spin A + C",
        actionLabel = "Spin",
        usesSensor = true
    ),
    POCKET_DICE(
        title = "Pocket Dice",
        shortLabel = "Dice",
        subtitle = "Shake to roll 1–6 on Arc C",
        actionLabel = "Roll",
        usesSensor = true
    ),
    SPIRIT_LEVEL(
        title = "Spirit Level",
        shortLabel = "Level",
        subtitle = "Live bubble balance on Arc C (±1°)",
        actionLabel = null,
        usesSensor = true
    ),
    TUG_OF_WAR(
        title = "Tug-of-War",
        shortLabel = "Tug",
        subtitle = "2-player split-screen tap battle",
        actionLabel = "Rematch",
        usesSensor = false
    ),
    DAYLIGHT_ARC(
        title = "Daylight Arc",
        shortLabel = "Sun",
        subtitle = "6 AM – 10 PM ambient sun position",
        actionLabel = "Refresh",
        usesSensor = false
    ),
    GLYPH_PET(
        title = "Glyph Pet",
        shortLabel = "Pet",
        subtitle = "Breathes at rest · dizzy when shaken",
        actionLabel = "Shake",
        usesSensor = true
    ),
    LIE_DETECTOR(
        title = "Lie Detector",
        shortLabel = "Lie",
        subtitle = "Heartbeat tension · corners hide truth/lie",
        actionLabel = "Test",
        usesSensor = false
    ),
    AIR_DRUM(
        title = "Air-Drum",
        shortLabel = "Drums",
        subtitle = "Flick for Kick (C), Snare (A), Hi-Hat (B)",
        actionLabel = "Kick",
        usesSensor = true
    ),
    GLYPH_CLOCK(
        title = "Glyph Clock",
        shortLabel = "Clock",
        subtitle = "Hours on C · Minutes on A · Seconds on B",
        actionLabel = "Refresh",
        usesSensor = false
    ),
    RPS_GAME(
        title = "Rock Paper Scissors",
        shortLabel = "RPS",
        subtitle = "Shake or tap for 3-beat reveal",
        actionLabel = "Play",
        usesSensor = true
    ),
    COMPASS(
        title = "North Compass",
        shortLabel = "Compass",
        subtitle = "Live magnetic North needle on C + A",
        actionLabel = null,
        usesSensor = true
    ),
    STOPWATCH(
        title = "Stopwatch",
        shortLabel = "Watch",
        subtitle = "Seconds sweep C + A · Minutes on B",
        actionLabel = "Start / Pause",
        usesSensor = false
    ),
    BATTERY_ORB(
        title = "Battery Orb",
        shortLabel = "Battery",
        subtitle = "Live % gauge on C · Charge flow on B",
        actionLabel = "Refresh",
        usesSensor = false
    )
}

/**
 * Binds an incoming notification's app package or sender/title keyword to a saved Glyph sequence.
 */
@Serializable
data class VipGlyphRule(
    val id: String = UUID.randomUUID().toString(),
    val matchText: String,
    val sequenceId: String,
    val sequenceName: String,
    val isComposerSequence: Boolean = true
)

/**
 * Detection strategy for the rear Strip B Recording Indicator tally light.
 */
enum class RecordingDetectionMode(val label: String, val subtitle: String) {
    VIDEO_ONLY("Video Only", "Active video only (camera + mic, or Nothing Camera timer/stop/pause)"),
    CAMERA_ACTIVE("Camera Active", "Camera Active Only (All cameras + stock Nothing Camera)"),
    VIDEO_AND_VOICE("Video + Voice", "Video + Voice Recordings")
}

/**
 * Camcorder tally blink curve for the selected Strip B pixel(s).
 */
enum class RecordingBlinkStyle(val label: String, val subtitle: String) {
    SMOOTH_PULSE("Smooth Pulse", "Cinematic fade 0 → max → 0 (~1.1s)"),
    CRISP_TALLY("Crisp Tally", "Sharp camcorder on/off blink")
}

/**
 * Target selector constants for Strip B (`B1–B5` → SDK indices `31..35`).
 */
object RecordingIndicatorDefaults {
    const val FULL_B_STRIP = -1
    const val DEFAULT_PIXEL = FULL_B_STRIP // Full Strip B (indices 31..35)
    const val DEFAULT_BRIGHTNESS = 0.85f
}

/**
 * Action triggered when the user shakes the Phone (3a) while Shake to Glyph is armed.
 */
enum class ShakeGlyphMode(val label: String, val subtitle: String) {
    TORCH_TOGGLE("Torch", "Toggle full 36-LED Glyph torch on/off"),
    PULSE_BURST("Pulse", "Smooth 3-pulse wave across C, A & B"),
    QUICK_FLASH("Flash", "Brief 3-second all-LED flash")
}

/**
 * Default configuration constants for the Shake to Glyph foreground service.
 */
object ShakeGlyphDefaults {
    const val DEFAULT_ENABLED = false
    const val DEFAULT_SENSITIVITY = 0.55f
    const val DEFAULT_BRIGHTNESS = 0.85f
    const val DEFAULT_ALLOW_LOCKED = false
}

/**
 * Quick Settings Tile (`Glyph3A`) mode toggled on single tap from the notification shade.
 */
enum class QuickTileMode(val label: String, val subtitleActive: String, val subtitleIdle: String) {
    GLYPH_TOYS("Glyph Toys", "Toy Active", "Tap: Toys"),
    VISUALIZER("Pro Music Visualizer", "Visualizer LIVE", "Tap: Visualizer"),
    TORCH("Glyph Torch", "Torch ON", "Tap: Torch"),
    LAST_SEQUENCE("Last Recorded Sequence", "Sequence LIVE", "Tap: Sequence")
}

/**
 * Audio capture source preference for the Pro FFT Music Visualizer.
 */
enum class VisualizerSource(val label: String) {
    AUTO("Auto"),
    OUTPUT_MIX("Output Mix"),
    MIC("Mic")
}

/**
 * Pro FFT Music Visualizer modes driven by Sub-Bass / Bass / Mids / Treble + Beat-Drop detection.
 */
enum class VisualizerMode(val label: String, val subtitle: String) {
    SPECTRUM_SPLIT("Spectrum Split", "Sub/Bass→C, Mids→A, Treble→B with peak caps"),
    DROP_SHOCKWAVE("Drop Shockwave", "Beat drops blast waves outward from B through C & A"),
    PEAK_METER("Peak Meter", "Dual-arc VU bars with smooth floating peak-hold"),
    LIQUID_PULSE("Liquid Pulse", "Organic phase wave breathing with Sub-Bass energy")
}

/**
 * Top-level Studio navigation tabs.
 */
enum class StudioTab(val route: String, val label: String) {
    DASHBOARD("dashboard", "Home"),
    EDITOR("editor", "Edit"),
    COMPOSER("composer", "Comp"),
    TOYS("toys", "Toys"),
    LAB("lab", "Lab"),
    PLAY("play", "Play"),
    UTILITIES("utilities", "Util")
}
