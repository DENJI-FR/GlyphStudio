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
 * On-device microphone visualizer modes.
 */
enum class VisualizerMode(val label: String, val subtitle: String) {
    PULSE("Pulse", "Bass breathes the whole ring, highs sparkle B"),
    WAVE("Wave", "Spectrum ripples clockwise across C → A → B"),
    BEAT("Beat", "Sharp onset detector fires high-contrast flashes"),
    GLOW("Glow", "Smooth Bass→C, Mid→A, Treble→B energy meters")
}

/**
 * Top-level Studio navigation tabs.
 */
enum class StudioTab(val route: String, val label: String) {
    DASHBOARD("dashboard", "Dashboard"),
    EDITOR("editor", "Editor"),
    ANIMATOR("animator", "Animator"),
    LAB("lab", "Lab"),
    UTILITIES("utilities", "Utilities")
}
