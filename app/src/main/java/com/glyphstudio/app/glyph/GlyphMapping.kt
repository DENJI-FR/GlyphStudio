package com.glyphstudio.app.glyph

import com.nothing.ketchum.Glyph
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Zones on the Nothing Phone (3a) / (3a) Pro Glyph Interface (36 channels).
 */
enum class GlyphArc(val shortLabel: String, val displayName: String, val range: IntRange) {
    C("C", "Arc C (Left/Top)", GlyphMapping.C_RANGE),
    A("A", "Arc A (Right)", GlyphMapping.A_RANGE),
    B("B", "Strip B (Bottom)", GlyphMapping.B_RANGE)
}

/**
 * Physical arc descriptor for rendering a single curved LED segment on the Phone (3a) ring.
 * Angles follow Compose/Android Canvas coordinates: 0° = 3 o'clock, 90° = 6 o'clock, clockwise positive.
 */
data class GlyphSegmentSpec(
    val index: Int,
    val label: String,
    val arc: GlyphArc,
    val startAngleDeg: Float,
    val sweepAngleDeg: Float
) {
    val centerAngleDeg: Float
        get() = GlyphMapping.normalizeAngle(startAngleDeg + sweepAngleDeg * 0.5f)
}

/**
 * Exact 36-channel mapping and angular geometry for Nothing Phone (3a) / (3a) Pro (model 24111).
 *
 * Official Nothing Glyph Developer Kit mapping (`Glyph.Code_24111`):
 * - C1–C20 → indices  0..19 (C1 bottom-left, C20 top-right)
 * - A1–A11 → indices 20..30 (A1 top-right, A11 bottom-right)
 * - B1–B5  → indices 31..35 (B1 bottom-right, B5 bottom-left / top-left of B)
 */
object GlyphMapping {
    const val CHANNEL_COUNT = 36

    // Official Nothing Glyph SDK default max LED value (GlyphFrame.DEFAULT_LIGHT = 4000).
    const val MAX_HARDWARE_BRIGHTNESS = 4000

    val C_RANGE: IntRange = Glyph.Code_24111.C_1..Glyph.Code_24111.C_20 // 0..19
    val A_RANGE: IntRange = Glyph.Code_24111.A_1..Glyph.Code_24111.A_11 // 20..30
    val B_RANGE: IntRange = Glyph.Code_24111.B_1..Glyph.Code_24111.B_5  // 31..35

    /**
     * Exact segment geometry ordered by SDK channel index `0..35`.
     * Clockwise around the horizontal camera bar:
     *   C1 (138°) → C20 (306°) | gap | A1 (324°) → A11 (54°) | gap | B1 (72°) → B5 (120°) | gap
     */
    val segments: List<GlyphSegmentSpec> = buildList {
        addArcSegments(
            arc = GlyphArc.C,
            prefix = "C",
            firstSdkIndex = Glyph.Code_24111.C_1,
            count = 20,
            arcStartDeg = 138f,
            arcTotalSweepDeg = 168f,
            gapDeg = 1.4f
        )
        addArcSegments(
            arc = GlyphArc.A,
            prefix = "A",
            firstSdkIndex = Glyph.Code_24111.A_1,
            count = 11,
            arcStartDeg = 324f,
            arcTotalSweepDeg = 90f,
            gapDeg = 1.5f
        )
        addArcSegments(
            arc = GlyphArc.B,
            prefix = "B",
            firstSdkIndex = Glyph.Code_24111.B_1,
            count = 5,
            arcStartDeg = 72f,
            arcTotalSweepDeg = 48f,
            gapDeg = 2.0f
        )
    }.sortedBy { it.index }

    /**
     * Clockwise traversal order around the entire ring (convenient for waves, comets, physics).
     * Because C(0..19) → A(20..30) → B(31..35) runs continuously clockwise, indices match directly.
     */
    val clockwiseOrder: IntArray = IntArray(CHANNEL_COUNT) { it }

    /**
     * Precomputed left↔right mirror partner for every segment across the vertical centerline.
     */
    val mirrorIndex: IntArray = IntArray(CHANNEL_COUNT) { i ->
        val angle = segments[i].centerAngleDeg
        val reflected = normalizeAngle(180f - angle)
        segments.minByOrNull { angularDistance(it.centerAngleDeg, reflected) }?.index ?: i
    }

    fun arcOf(index: Int): GlyphArc = when (index) {
        in C_RANGE -> GlyphArc.C
        in A_RANGE -> GlyphArc.A
        else -> GlyphArc.B
    }

    fun labelOf(index: Int): String = segments[index.coerceIn(0, CHANNEL_COUNT - 1)].label

    /**
     * Finds the segment whose arc spans [angleDeg], allowing a generous [toleranceDeg] margin.
     */
    fun findSegmentAtAngle(angleDeg: Float, toleranceDeg: Float = 4.5f): Int? {
        val norm = normalizeAngle(angleDeg)
        // Exact hit inside arc bounds first.
        for (seg in segments) {
            if (isAngleWithinArc(norm, seg.startAngleDeg, seg.sweepAngleDeg)) {
                return seg.index
            }
        }
        // Fallback to nearest segment within tolerance (smooth dragging across tiny inter-segment gaps).
        val nearest = segments.minByOrNull { angularDistance(it.centerAngleDeg, norm) } ?: return null
        val maxDist = nearest.sweepAngleDeg * 0.5f + toleranceDeg
        return if (angularDistance(nearest.centerAngleDeg, norm) <= maxDist) nearest.index else null
    }

    /**
     * Returns unit-circle (x, y) vector pointing to segment center (useful for physics gravity projection).
     */
    fun segmentUnitVector(index: Int): Pair<Float, Float> {
        val rad = Math.toRadians(segments[index.coerceIn(0, CHANNEL_COUNT - 1)].centerAngleDeg.toDouble())
        return cos(rad).toFloat() to sin(rad).toFloat()
    }

    fun normalizeAngle(deg: Float): Float {
        var a = deg % 360f
        if (a < 0f) a += 360f
        return a
    }

    fun angularDistance(a: Float, b: Float): Float {
        val diff = abs(normalizeAngle(a) - normalizeAngle(b))
        return if (diff > 180f) 360f - diff else diff
    }

    private fun isAngleWithinArc(angle: Float, start: Float, sweep: Float): Boolean {
        val rel = normalizeAngle(angle - start)
        return rel <= sweep
    }

    private fun MutableList<GlyphSegmentSpec>.addArcSegments(
        arc: GlyphArc,
        prefix: String,
        firstSdkIndex: Int,
        count: Int,
        arcStartDeg: Float,
        arcTotalSweepDeg: Float,
        gapDeg: Float
    ) {
        val step = arcTotalSweepDeg / count
        val segSweep = (step - gapDeg).coerceAtLeast(1f)
        for (i in 0 until count) {
            val start = normalizeAngle(arcStartDeg + i * step + gapDeg * 0.5f)
            add(
                GlyphSegmentSpec(
                    index = firstSdkIndex + i,
                    label = "$prefix${i + 1}",
                    arc = arc,
                    startAngleDeg = start,
                    sweepAngleDeg = segSweep
                )
            )
        }
    }
}
