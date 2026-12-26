package com.glyphstudio.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.ui.theme.GlyphOff
import com.glyphstudio.app.ui.theme.GlyphOffRim
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-accurate curved 36-segment Glyph LED tube renderer for Nothing Phone (3a) / (3a) Pro.
 *
 * Draws bent arc segments (NOT dots) around the iconic horizontal Phone (3a) camera bar:
 * - Arc C (C1–C20, indices 0..19): left-to-top long arc
 * - Arc A (A1–A11, indices 20..30): right arc
 * - Strip B (B1–B5, indices 31..35): bottom short arc
 *
 * Supports optional interactive single-tap toggle AND smooth drag-to-paint / drag-to-erase.
 */
@Composable
fun GlyphRingCanvas(
    frame: FloatArray,
    modifier: Modifier = Modifier,
    masterBrightness: Float = 1f,
    interactive: Boolean = false,
    showCameraModule: Boolean = true,
    showLabels: Boolean = false,
    showArcGuides: Boolean = false,
    tiltIndicator: Pair<Float, Float>? = null,
    selectedSegment: Int? = null,
    onSegmentTap: ((Int) -> Unit)? = null,
    onSegmentDrag: ((Int, Boolean) -> Unit)? = null,
    onSegmentPressStart: ((Int) -> Unit)? = null,
    onSegmentPressMove: ((Int?, Int) -> Unit)? = null,
    onSegmentPressEnd: ((Int) -> Unit)? = null
) {
    val currentOnTap by rememberUpdatedState(onSegmentTap)
    val currentOnDrag by rememberUpdatedState(onSegmentDrag)
    val currentOnPressStart by rememberUpdatedState(onSegmentPressStart)
    val currentOnPressMove by rememberUpdatedState(onSegmentPressMove)
    val currentOnPressEnd by rememberUpdatedState(onSegmentPressEnd)

    val hasPressCallbacks = onSegmentPressStart != null || onSegmentPressMove != null || onSegmentPressEnd != null
    val hasLegacyCallbacks = onSegmentTap != null || onSegmentDrag != null

    val gestureModifier = if (interactive && hasPressCallbacks) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                var activeSegment = hitTestSegment(down.position, w, h)
                if (activeSegment != null) {
                    currentOnPressStart?.invoke(activeSegment)
                    down.consume()
                }
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        activeSegment?.let { currentOnPressEnd?.invoke(it) }
                        change.consume()
                        break
                    }
                    val hovered = hitTestSegment(change.position, w, h)
                    if (hovered != null && hovered != activeSegment) {
                        val prev = activeSegment
                        activeSegment = hovered
                        currentOnPressMove?.invoke(prev, hovered)
                    } else if (hovered == null && activeSegment != null) {
                        // Finger slid off ring: release active hold cleanly.
                        currentOnPressEnd?.invoke(activeSegment)
                        activeSegment = null
                    }
                    change.consume()
                }
            }
        }
    } else if (interactive && hasLegacyCallbacks) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val hitStart = hitTestSegment(down.position, w, h)
                var lastSegment = hitStart
                var dragged = false

                if (hitStart != null) {
                    down.consume()
                }

                drag(down.id) { change ->
                    val seg = hitTestSegment(change.position, w, h)
                    if (!dragged && hypot(
                            change.position.x - down.position.x,
                            change.position.y - down.position.y
                        ) > 8f
                    ) {
                        dragged = true
                        hitStart?.let { currentOnDrag?.invoke(it, true) }
                    }
                    if (dragged && seg != null && seg != lastSegment) {
                        currentOnDrag?.invoke(seg, false)
                        lastSegment = seg
                    }
                    change.consume()
                }

                if (!dragged && hitStart != null) {
                    currentOnTap?.invoke(hitStart)
                }
            }
        }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .aspectRatio(1f)
            .then(gestureModifier)
    ) {
        val side = min(size.width, size.height)
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val isMini = side < 140f
        val ringRadius = if (showLabels) side * 0.36f else side * 0.405f
        val tubeStroke = when {
            isMini -> (side * 0.085f).coerceAtLeast(3.2f)
            else -> (side * 0.048f).coerceAtLeast(8f)
        }

        // Subtle recessed dot-matrix chassis backdrop on large canvases
        if (!isMini && showCameraModule) {
            drawCircle(
                color = Color(0xFF0A0A0A),
                radius = ringRadius + tubeStroke * 1.45f,
                center = center
            )
            drawCircle(
                color = Color(0xFF1A1A1A),
                radius = ringRadius + tubeStroke * 1.45f,
                center = center,
                style = Stroke(width = 1.2f)
            )
            drawDotMatrixBackdrop(center = center, radius = ringRadius - tubeStroke * 0.9f)
        }

        // Optional subtle arc guide tracks (C / A / B)
        if (showArcGuides && !isMini) {
            drawArcGuideTrack(center, ringRadius + tubeStroke * 0.85f, 138f, 168f)
            drawArcGuideTrack(center, ringRadius + tubeStroke * 0.85f, 324f, 90f)
            drawArcGuideTrack(center, ringRadius + tubeStroke * 0.85f, 72f, 48f)
        }

        // Iconic horizontal camera bar silhouette of the Nothing Phone (3a)
        if (showCameraModule) {
            drawCameraBarSilhouette(center = center, ringRadius = ringRadius, isMini = isMini)
        }

        // Physics Lab gravity direction indicator
        if (tiltIndicator != null && !isMini) {
            val (tx, ty) = tiltIndicator
            val arrowLen = ringRadius * 0.52f
            val tip = Offset(center.x + tx * arrowLen, center.y + ty * arrowLen)
            drawLine(
                color = NothingRed.copy(alpha = 0.55f),
                start = center,
                end = tip,
                strokeWidth = 3f,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = NothingRed,
                radius = 6f,
                center = tip
            )
        }

        val topLeft = Offset(center.x - ringRadius, center.y - ringRadius)
        val arcSize = Size(ringRadius * 2f, ringRadius * 2f)

        // Pass 1: Soft outer LED bloom halo for active segments
        for (seg in GlyphMapping.segments) {
            val raw = if (seg.index < frame.size) frame[seg.index].coerceIn(0f, 1f) else 0f
            val lit = (raw * masterBrightness).coerceIn(0f, 1f)
            if (lit <= 0.01f) continue

            if (!isMini) {
                drawArc(
                    color = GlyphWhite.copy(alpha = lit * 0.14f),
                    startAngle = seg.startAngleDeg,
                    sweepAngle = seg.sweepAngleDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = tubeStroke * 2.35f, cap = StrokeCap.Round)
                )
            }
            drawArc(
                color = GlyphWhite.copy(alpha = lit * 0.30f),
                startAngle = seg.startAngleDeg,
                sweepAngle = seg.sweepAngleDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = tubeStroke * 1.55f, cap = StrokeCap.Round)
            )
        }

        // Pass 2: Recessed housing bezel + crisp LED diffuser core
        for (seg in GlyphMapping.segments) {
            val raw = if (seg.index < frame.size) frame[seg.index].coerceIn(0f, 1f) else 0f
            val lit = (raw * masterBrightness).coerceIn(0f, 1f)

            // Outer housing rim
            drawArc(
                color = if (selectedSegment == seg.index) NothingRed else GlyphOffRim,
                startAngle = seg.startAngleDeg,
                sweepAngle = seg.sweepAngleDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = tubeStroke + if (isMini) 1f else 2.2f, cap = StrokeCap.Round)
            )

            // Dark diffuser channel when OFF
            drawArc(
                color = GlyphOff,
                startAngle = seg.startAngleDeg,
                sweepAngle = seg.sweepAngleDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = tubeStroke - if (isMini) 0.4f else 1.2f, cap = StrokeCap.Round)
            )

            // Lit white phosphor LED core when ON
            if (lit > 0.01f) {
                val coreColor = lerpColor(Color(0xFF3E3E3E), GlyphWhite, lit)
                drawArc(
                    color = coreColor,
                    startAngle = seg.startAngleDeg,
                    sweepAngle = seg.sweepAngleDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = tubeStroke - if (isMini) 0.5f else 1.5f, cap = StrokeCap.Round)
                )
            }
        }

        // Pass 3: Endpoint labels for Editor precision
        if (showLabels && !isMini) {
            val labelIndices = intArrayOf(0, 9, 19, 20, 25, 30, 31, 35)
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.argb(190, 180, 180, 180)
                textSize = (side * 0.032f).coerceIn(18f, 30f)
                typeface = android.graphics.Typeface.MONOSPACE
                textAlign = android.graphics.Paint.Align.CENTER
            }
            val labelRadius = ringRadius + tubeStroke * 1.48f
            for (idx in labelIndices) {
                val seg = GlyphMapping.segments[idx]
                val rad = Math.toRadians(seg.centerAngleDeg.toDouble())
                val x = center.x + cos(rad).toFloat() * labelRadius
                val y = center.y + sin(rad).toFloat() * labelRadius + paint.textSize * 0.35f
                drawContext.canvas.nativeCanvas.drawText(seg.label, x, y, paint)
            }
        }
    }
}

private fun DrawScope.drawDotMatrixBackdrop(center: Offset, radius: Float) {
    val step = (radius / 5.5f).coerceAtLeast(16f)
    val dotR = 1.6f
    var y = -radius
    while (y <= radius) {
        var x = -radius
        while (x <= radius) {
            if (hypot(x, y) <= radius) {
                drawCircle(
                    color = Color(0xFF1E1E1E),
                    radius = dotR,
                    center = Offset(center.x + x, center.y + y)
                )
            }
            x += step
        }
        y += step
    }
}

private fun DrawScope.drawArcGuideTrack(
    center: Offset,
    radius: Float,
    startDeg: Float,
    sweepDeg: Float
) {
    drawArc(
        color = HairlineBorder,
        startAngle = startDeg,
        sweepAngle = sweepDeg,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = 1.5f, cap = StrokeCap.Round)
    )
}

private fun DrawScope.drawCameraBarSilhouette(
    center: Offset,
    ringRadius: Float,
    isMini: Boolean
) {
    val pillW = ringRadius * 1.18f
    val pillH = ringRadius * 0.48f
    val pillTopLeft = Offset(center.x - pillW * 0.5f, center.y - pillH * 0.5f)
    drawRoundRect(
        color = if (isMini) Color(0xFF121212) else Color(0xFF0F0F0F),
        topLeft = pillTopLeft,
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(pillH * 0.5f, pillH * 0.5f)
    )
    if (!isMini) {
        drawRoundRect(
            color = Color(0xFF222222),
            topLeft = pillTopLeft,
            size = Size(pillW, pillH),
            cornerRadius = CornerRadius(pillH * 0.5f, pillH * 0.5f),
            style = Stroke(width = 1.3f)
        )
    }

    // Three subtle camera lens rings inside the horizontal pill
    val lensR = pillH * 0.28f
    val offsets = listOf(-pillW * 0.29f, 0f, pillW * 0.29f)
    offsets.forEachIndexed { idx, dx ->
        val cx = center.x + dx
        val cy = center.y
        drawCircle(
            color = Color(0xFF050505),
            radius = if (idx == 1) lensR * 1.08f else lensR,
            center = Offset(cx, cy)
        )
        if (!isMini) {
            drawCircle(
                color = Color(0xFF262626),
                radius = if (idx == 1) lensR * 1.08f else lensR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.5f)
            )
            drawCircle(
                color = Color(0xFF171717),
                radius = lensR * 0.48f,
                center = Offset(cx, cy)
            )
        }
    }
}

private fun hitTestSegment(pos: Offset, width: Float, height: Float): Int? {
    val cx = width * 0.5f
    val cy = height * 0.5f
    val dx = pos.x - cx
    val dy = pos.y - cy
    val side = min(width, height)
    val dist = hypot(dx, dy)
    val minR = side * 0.20f
    val maxR = side * 0.49f
    if (dist !in minR..maxR) return null

    val angle = GlyphMapping.normalizeAngle(Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat())
    return GlyphMapping.findSegmentAtAngle(angle, toleranceDeg = 5.5f)
}

private fun lerpColor(start: Color, stop: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (stop.red - start.red) * f,
        green = start.green + (stop.green - start.green) * f,
        blue = start.blue + (stop.blue - start.blue) * f,
        alpha = start.alpha + (stop.alpha - start.alpha) * f
    )
}
