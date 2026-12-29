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
 * Hardware-accurate rear-view 36-segment Glyph LED tube renderer for Nothing Phone (3a).
 *
 * Matches Nothing's official 3-arc layout around the horizontal triple-camera pill bar:
 * - Arc C (`C1–C20`, indices  0..19): top-left arc
 * - Arc A (`A1–A11`, indices 20..30): right arc
 * - Strip B (`B1–B5`, indices 31..35): bottom-left arc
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
        val ringRadius = if (showLabels) side * 0.37f else side * 0.425f
        val tubeStroke = when {
            isMini -> (side * 0.082f).coerceAtLeast(2.8f)
            else -> (side * 0.050f).coerceAtLeast(8f)
        }

        // Whisper-clean outer alignment circle (only on large previews)
        if (showArcGuides && !isMini) {
            drawCircle(
                color = Color(0xFF141414),
                radius = ringRadius,
                center = center,
                style = Stroke(width = 1f)
            )
            drawArcGuideTrack(center, ringRadius + tubeStroke * 0.92f, GlyphMapping.ARC_C_START_DEG, GlyphMapping.ARC_C_SWEEP_DEG)
            drawArcGuideTrack(center, ringRadius + tubeStroke * 0.92f, GlyphMapping.ARC_A_START_DEG, GlyphMapping.ARC_A_SWEEP_DEG)
            drawArcGuideTrack(center, ringRadius + tubeStroke * 0.92f, GlyphMapping.ARC_B_START_DEG, GlyphMapping.ARC_B_SWEEP_DEG)
        }

        // Iconic Nothing Phone (3a) horizontal triple-lens camera bar silhouette
        if (showCameraModule) {
            drawPhone3aCameraIsland(center = center, ringRadius = ringRadius, isMini = isMini)
        }

        // Minimal gravity vector needle for Physics Lab
        if (tiltIndicator != null && !isMini) {
            val (tx, ty) = tiltIndicator
            val needleLen = ringRadius * 0.54f
            val tip = Offset(center.x + tx * needleLen, center.y + ty * needleLen)
            drawLine(
                color = NothingRed.copy(alpha = 0.7f),
                start = center,
                end = tip,
                strokeWidth = 2.2f,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = NothingRed,
                radius = 4.5f,
                center = tip
            )
            drawCircle(
                color = Color(0xFF3A3A3A),
                radius = 2.5f,
                center = center
            )
        }

        val topLeft = Offset(center.x - ringRadius, center.y - ringRadius)
        val arcSize = Size(ringRadius * 2f, ringRadius * 2f)

        // Pass 1: Continuous recessed phosphor trough per arc so each strip looks like a single physical LED tube
        val arcSpans = arrayOf(
            GlyphMapping.ARC_C_START_DEG to GlyphMapping.ARC_C_SWEEP_DEG,
            GlyphMapping.ARC_A_START_DEG to GlyphMapping.ARC_A_SWEEP_DEG,
            GlyphMapping.ARC_B_START_DEG to GlyphMapping.ARC_B_SWEEP_DEG
        )
        for ((start, sweep) in arcSpans) {
            drawArc(
                color = GlyphOffRim,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = tubeStroke + if (isMini) 1.2f else 2.6f, cap = StrokeCap.Round)
            )
            drawArc(
                color = GlyphOff,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = tubeStroke, cap = StrokeCap.Round)
            )
        }

        // Pass 2: Soft ambient LED bloom around active segments
        for (seg in GlyphMapping.segments) {
            val raw = if (seg.index < frame.size) frame[seg.index].coerceIn(0f, 1f) else 0f
            val lit = (raw * masterBrightness).coerceIn(0f, 1f)
            if (lit <= 0.015f) continue

            if (!isMini) {
                drawArc(
                    color = GlyphWhite.copy(alpha = lit * 0.12f),
                    startAngle = seg.startAngleDeg,
                    sweepAngle = seg.sweepAngleDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = tubeStroke * 2.5f, cap = StrokeCap.Round)
                )
            }
            drawArc(
                color = GlyphWhite.copy(alpha = lit * 0.28f),
                startAngle = seg.startAngleDeg,
                sweepAngle = seg.sweepAngleDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = tubeStroke * 1.55f, cap = StrokeCap.Round)
            )
        }

        // Pass 3: Crisp active segment diffuser cores + subtle selection ring
        for (seg in GlyphMapping.segments) {
            val raw = if (seg.index < frame.size) frame[seg.index].coerceIn(0f, 1f) else 0f
            val lit = (raw * masterBrightness).coerceIn(0f, 1f)

            if (selectedSegment == seg.index && !isMini) {
                drawArc(
                    color = NothingRed,
                    startAngle = seg.startAngleDeg - 0.3f,
                    sweepAngle = seg.sweepAngleDeg + 0.6f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = tubeStroke + 5f, cap = StrokeCap.Round)
                )
            }

            if (lit > 0.015f) {
                val coreColor = lerpColor(Color(0xFF424242), GlyphWhite, lit)
                drawArc(
                    color = coreColor,
                    startAngle = seg.startAngleDeg,
                    sweepAngle = seg.sweepAngleDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = tubeStroke - if (isMini) 0.5f else 1.8f, cap = StrokeCap.Round)
                )
            }
        }

        // Pass 4: Quiet endpoint labels for Editor / Composer accuracy
        if (showLabels && !isMini) {
            val labels = listOf(
                0 to "C1",
                19 to "C20",
                20 to "A1",
                30 to "A11",
                31 to "B1",
                35 to "B5"
            )
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.argb(145, 165, 165, 165)
                textSize = (side * 0.029f).coerceIn(17f, 27f)
                typeface = android.graphics.Typeface.MONOSPACE
                textAlign = android.graphics.Paint.Align.CENTER
            }
            val labelRadius = ringRadius + tubeStroke * 1.8f
            for ((idx, text) in labels) {
                val seg = GlyphMapping.segments[idx]
                val rad = Math.toRadians(seg.centerAngleDeg.toDouble())
                val x = center.x + cos(rad).toFloat() * labelRadius
                val y = center.y + sin(rad).toFloat() * labelRadius + paint.textSize * 0.35f
                drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
            }
        }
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
        style = Stroke(width = 1f, cap = StrokeCap.Round)
    )
}

/**
 * Draws the standard Nothing Phone (3a) rear camera island:
 * a horizontal pill-shaped bar housing 3 circular lenses in a single row,
 * with the LED flash positioned above the bar (no 3a Pro circular periscope module).
 */
private fun DrawScope.drawPhone3aCameraIsland(
    center: Offset,
    ringRadius: Float,
    isMini: Boolean
) {
    val housingR = ringRadius * 0.80f
    // Subtle translucent coil backing circle inside the 3 Glyph strips
    drawCircle(
        color = Color(0xFF070707),
        radius = housingR,
        center = center
    )
    if (!isMini) {
        drawCircle(
            color = Color(0xFF171717),
            radius = housingR,
            center = center,
            style = Stroke(width = 1f)
        )
    }

    // Horizontal stadium / pill camera bar
    val barW = ringRadius * 1.38f
    val barH = ringRadius * 0.48f
    val barCenterY = center.y + ringRadius * 0.04f
    val barTopLeft = Offset(center.x - barW * 0.5f, barCenterY - barH * 0.5f)
    val barCorner = CornerRadius(barH * 0.5f, barH * 0.5f)

    // Subtle LED flash positioned above the horizontal camera bar
    if (!isMini) {
        val flashCenter = Offset(center.x, barCenterY - barH * 0.96f)
        val flashR = ringRadius * 0.095f
        drawCircle(color = Color(0xFF050505), radius = flashR, center = flashCenter)
        drawCircle(color = Color(0xFF282828), radius = flashR, center = flashCenter, style = Stroke(width = 1.1f))
        drawCircle(color = Color(0xFF2B2922), radius = flashR * 0.48f, center = flashCenter)
    }

    // Pill bar shell
    drawRoundRect(
        color = Color(0xFF0E0E0E),
        topLeft = barTopLeft,
        size = Size(barW, barH),
        cornerRadius = barCorner
    )
    if (!isMini) {
        drawRoundRect(
            color = Color(0xFF2A2A2A),
            topLeft = barTopLeft,
            size = Size(barW, barH),
            cornerRadius = barCorner,
            style = Stroke(width = 1.3f)
        )
        val inset = barH * 0.09f
        drawRoundRect(
            color = Color(0xFF181818),
            topLeft = Offset(barTopLeft.x + inset, barTopLeft.y + inset),
            size = Size(barW - inset * 2f, barH - inset * 2f),
            cornerRadius = CornerRadius((barH - inset * 2f) * 0.5f, (barH - inset * 2f) * 0.5f),
            style = Stroke(width = 0.8f)
        )
    }

    // Three circular lenses aligned horizontally in a single row (left: telephoto, center: main, right: ultrawide)
    val lensOffsetX = barW * 0.305f
    drawLens(Offset(center.x - lensOffsetX, barCenterY), barH * 0.30f, isMini)
    drawLens(Offset(center.x, barCenterY), barH * 0.34f, isMini)
    drawLens(Offset(center.x + lensOffsetX, barCenterY), barH * 0.28f, isMini)
}

private fun DrawScope.drawLens(center: Offset, radius: Float, isMini: Boolean) {
    drawCircle(color = Color(0xFF030303), radius = radius, center = center)
    if (!isMini) {
        drawCircle(color = Color(0xFF282828), radius = radius, center = center, style = Stroke(width = 1.2f))
        drawCircle(color = Color(0xFF161616), radius = radius * 0.62f, center = center, style = Stroke(width = 0.9f))
        drawCircle(color = Color(0xFF101318), radius = radius * 0.38f, center = center)
        drawCircle(
            color = Color(0xFF333944),
            radius = radius * 0.13f,
            center = Offset(center.x - radius * 0.16f, center.y - radius * 0.16f)
        )
    } else {
        drawCircle(color = Color(0xFF222222), radius = radius, center = center, style = Stroke(width = 0.8f))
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
    val maxR = side * 0.52f
    if (dist !in minR..maxR) return null

    val angle = GlyphMapping.normalizeAngle(Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat())
    return GlyphMapping.findSegmentAtAngle(angle, toleranceDeg = 7.0f)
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
