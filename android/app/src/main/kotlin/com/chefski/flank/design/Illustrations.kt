package com.chefski.flank.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Dashed line drawings for empty and failed states. Each draws itself in, then floats gently. */
enum class Illustration {
    /** No matches. */
    Calendar,
    /** No events. */
    Trophy,
    /** Nothing found. */
    Magnifier,
    /** No favourites. */
    Star,
    /** Offline, or loading failed. */
    Cloud,
    Newspaper,
    /** No stats. */
    Chart,
    /** Keep typing. */
    Pencil,
    /** Results are hidden. */
    ClosedEye,
}

@Composable
fun IllustrationView(illustration: Illustration, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val drawing = remember(illustration) { draw(illustration) }
    val color = Flank.colors.inkFaint
    // Seconds since the pen went down.
    val clock = remember(illustration) { Animatable(if (reduceMotion) End else 0f) }
    LaunchedEffect(illustration) {
        clock.animateTo(End, tween(((End - clock.value) * 1000).toInt(), easing = LinearEasing))
    }
    val drift = if (reduceMotion) null else {
        rememberInfiniteTransition(label = "float").animateFloat(
            0f, -6f, infiniteRepeatable(tween(2400, easing = EaseInOut), RepeatMode.Reverse), label = "drift",
        )
    }
    Spacer(
        modifier
            .size(128.dp, 104.dp)
            .graphicsLayer { translationY = (drift?.value ?: 0f).dp.toPx() }
            .drawWithCache {
                val measure = PathMeasure()
                val part = Path()
                onDrawBehind {
                    scale(density, Offset.Zero) {
                        for (stroke in drawing.strokes) {
                            val time = ((clock.value - stroke.delay) / 0.9f).coerceIn(0f, 1f)
                            // Round caps would show as a dot before the pen has touched down.
                            if (time == 0f) continue
                            val progress = PenEasing.transform(time)
                            val style = Stroke(
                                3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                                pathEffect = stroke.dash?.let { PathEffect.dashPathEffect(it) },
                            )
                            if (progress >= 1f) {
                                drawPath(stroke.path, color, style = style)
                            } else {
                                measure.setPath(stroke.path, false)
                                part.reset()
                                measure.getSegment(0f, measure.length * progress, part, true)
                                drawPath(part, color, style = style)
                            }
                        }
                        drawing.sparkles.forEachIndexed { index, sparkle ->
                            val time = ((clock.value - 0.7f - index * 0.12f) / 0.4f).coerceIn(0f, 1f)
                            if (time > 0f) {
                                val grown = 1f - (1f - time) * (1f - time)
                                scale(0.2f + 0.8f * grown, sparkle.center) { drawPath(sparkle.path, color, alpha = grown) }
                            }
                        }
                    }
                }
            },
    )
}

/** When the last stroke and sparkle are done. */
private const val End = 1.6f
private val PenEasing = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0.1f, 0.2f, 1f)

// MARK: The drawings, on a canvas of 128 × 104

private class PenStroke(val path: Path, val delay: Float, val dash: FloatArray?)

private class Sparkle(x: Float, y: Float, size: Float) {
    val center = Offset(x, y)

    /** A four-pointed star with hollow sides. */
    val path = Path().apply {
        val half = size / 2
        val points = listOf(Offset(x, y - half), Offset(x + half, y), Offset(x, y + half), Offset(x - half, y))
        moveTo(points[0].x, points[0].y)
        for (index in 1..4) {
            val from = points[index - 1]
            val to = points[index % 4]
            val control = center + ((from + to) / 2f - center) * 0.25f
            quadraticTo(control.x, control.y, to.x, to.y)
        }
        close()
    }
}

private class Drawing(val strokes: List<PenStroke>, val sparkles: List<Sparkle>)

/**
 * The outline: dashes sized to divide the path evenly, so a closed shape shows no seam where
 * the pen started.
 */
private fun dashed(path: Path, delay: Float = 0f): PenStroke {
    val length = PathMeasure().apply { setPath(path, false) }.length
    val period = length / (length / 11).roundToInt().coerceAtLeast(1)
    return PenStroke(path, delay, floatArrayOf(period * 0.45f, period * 0.55f))
}

/** Details inside the outline, drawn after it. */
private fun solid(path: Path, delay: Float = 0.35f) = PenStroke(path, delay, null)

private fun line(x1: Float, y1: Float, x2: Float, y2: Float) = Path().apply {
    moveTo(x1, y1)
    lineTo(x2, y2)
}

private fun box(x: Float, y: Float, width: Float, height: Float, radius: Float) = Path().apply {
    addRoundRect(RoundRect(Rect(x, y, x + width, y + height), CornerRadius(radius)))
}

private fun draw(illustration: Illustration): Drawing = when (illustration) {
    Illustration.Calendar -> Drawing(
        listOf(
            dashed(box(28f, 22f, 72f, 66f, 18f)),
            solid(line(48f, 14f, 48f, 28f), 0.3f),
            solid(line(80f, 14f, 80f, 28f), 0.38f),
            solid(line(44f, 46f, 84f, 46f), 0.46f),
            solid(line(46f, 66f, 54f, 66f), 0.56f),
        ),
        listOf(Sparkle(113f, 24f, 13f), Sparkle(14f, 70f, 10f), Sparkle(104f, 10f, 7f)),
    )

    Illustration.Trophy -> {
        val cup = Path().apply {
            moveTo(42f, 18f)
            lineTo(86f, 18f)
            lineTo(86f, 38f)
            cubicTo(86f, 54f, 76f, 64f, 64f, 64f)
            cubicTo(52f, 64f, 42f, 54f, 42f, 38f)
            close()
        }
        fun handle(x: Float, outward: Float) = Path().apply {
            moveTo(x, 25f)
            cubicTo(x + outward, 23f, x + outward, 46f, x - outward * 0.12f, 48f)
        }
        Drawing(
            listOf(
                dashed(cup),
                solid(handle(34f, -20f)),
                solid(handle(94f, 20f)),
                solid(line(64f, 71f, 64f, 80f), 0.5f),
                solid(line(48f, 88f, 80f, 88f), 0.56f),
            ),
            listOf(Sparkle(114f, 64f, 12f), Sparkle(18f, 72f, 9f), Sparkle(104f, 10f, 7f)),
        )
    }

    Illustration.Magnifier -> Drawing(
        listOf(
            dashed(Path().apply { addOval(Rect(27f, 16f, 85f, 74f)) }),
            solid(line(82f, 71f, 98f, 87f)),
            solid(Path().apply { arcTo(Rect(39f, 28f, 73f, 62f), 190f, 60f, true) }, 0.55f),
        ),
        listOf(Sparkle(104f, 30f, 13f), Sparkle(20f, 80f, 9f), Sparkle(94f, 12f, 7f)),
    )

    Illustration.Star -> {
        val points = List(10) { index ->
            val radius = if (index % 2 == 0) 42f else 23f
            val angle = index * PI.toFloat() / 5 - PI.toFloat() / 2
            Offset(64f + radius * cos(angle), 54f + radius * sin(angle))
        }
        val outline = Path().apply {
            // Start halfway along an edge, so every corner can be rounded.
            val start = (points[9] + points[0]) / 2f
            moveTo(start.x, start.y)
            for (index in points.indices) {
                val corner = points[index]
                val before = points[(index + 9) % 10] - corner
                val after = points[(index + 1) % 10] - corner
                val cut = if (index % 2 == 0) 8f else 3f
                val enter = corner + before / before.getDistance() * cut
                val leave = corner + after / after.getDistance() * cut
                lineTo(enter.x, enter.y)
                quadraticTo(corner.x, corner.y, leave.x, leave.y)
            }
            close()
        }
        Drawing(
            listOf(dashed(outline)),
            listOf(Sparkle(110f, 22f, 13f), Sparkle(17f, 26f, 9f), Sparkle(108f, 88f, 8f)),
        )
    }

    Illustration.Cloud -> Drawing(
        listOf(
            dashed(Path().apply {
                moveTo(42f, 78f)
                cubicTo(18f, 78f, 17f, 46f, 38f, 43f)
                cubicTo(42f, 14f, 78f, 12f, 84f, 38f)
                cubicTo(112f, 38f, 112f, 78f, 88f, 78f)
                close()
            }),
            solid(line(57f, 49f, 71f, 63f), 0.5f),
            solid(line(71f, 49f, 57f, 63f), 0.6f),
        ),
        listOf(Sparkle(110f, 26f, 12f), Sparkle(18f, 24f, 9f), Sparkle(100f, 92f, 7f)),
    )

    Illustration.Newspaper -> Drawing(
        listOf(
            dashed(box(32f, 12f, 64f, 80f, 16f)),
            solid(line(47f, 30f, 81f, 30f), 0.35f),
            solid(box(47f, 43f, 14f, 14f, 4.5f), 0.42f),
            solid(line(72f, 45f, 81f, 45f), 0.5f),
            solid(line(72f, 55f, 81f, 55f), 0.56f),
            solid(line(47f, 72f, 81f, 72f), 0.62f),
        ),
        listOf(Sparkle(112f, 30f, 13f), Sparkle(17f, 62f, 9f), Sparkle(108f, 84f, 7f)),
    )

    Illustration.Chart -> Drawing(
        listOf(
            dashed(box(29f, 52f, 18f, 30f, 8f)),
            dashed(box(55f, 18f, 18f, 64f, 8f), 0.12f),
            dashed(box(81f, 36f, 18f, 46f, 8f), 0.24f),
            solid(line(28f, 92f, 100f, 92f), 0.5f),
        ),
        listOf(Sparkle(36f, 30f, 12f), Sparkle(108f, 20f, 9f), Sparkle(16f, 66f, 7f)),
    )

    Illustration.Pencil -> {
        // Drawn lying down with its point to the left, then tilted.
        val tilt = Matrix().apply {
            translate(66f, 44f)
            rotateZ(-45f)
        }
        val body = Path().apply {
            moveTo(-44f, 0f)
            lineTo(-26f, -11f)
            lineTo(30f, -11f)
            arcTo(Rect(19f, -11f, 41f, 11f), -90f, 180f, false)
            lineTo(-26f, 11f)
            close()
            transform(tilt)
        }
        val band = line(20f, -5f, 20f, 5f).apply { transform(tilt) }
        val squiggle = Path().apply {
            moveTo(52f, 88f)
            repeat(3) {
                val x = 52f + it * 16
                cubicTo(x + 6, 78f, x + 10, 98f, x + 16, 88f)
            }
        }
        Drawing(
            listOf(dashed(body), solid(band, 0.45f), solid(squiggle, 0.55f)),
            listOf(Sparkle(34f, 26f, 12f), Sparkle(108f, 58f, 9f), Sparkle(50f, 12f, 7f)),
        )
    }

    Illustration.ClosedEye -> Drawing(
        listOf(
            dashed(Path().apply {
                moveTo(24f, 44f)
                quadraticTo(64f, 88f, 104f, 44f)
            }),
            solid(line(64f, 74f, 64f, 86f), 0.3f),
            solid(line(46f, 70f, 41f, 81f), 0.38f),
            solid(line(82f, 70f, 87f, 81f), 0.38f),
            solid(line(31f, 58f, 23f, 66f), 0.46f),
            solid(line(97f, 58f, 105f, 66f), 0.46f),
        ),
        listOf(Sparkle(108f, 26f, 13f), Sparkle(20f, 26f, 10f), Sparkle(64f, 26f, 7f)),
    )
}
