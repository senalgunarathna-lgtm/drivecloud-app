package com.drivecloud.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.drivecloud.app.ui.MotionLevel
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Panel2
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

private const val TWO_PI = (2 * PI).toFloat()

/** Progress bar whose filled part ripples while moving and lies flat when it isn't. */
@Composable
fun WavyProgressBar(progress: () -> Float, waving: Boolean, modifier: Modifier = Modifier) {
    val still = LocalMotion.current == MotionLevel.OFF
    val phase by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = TWO_PI,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "wavePhase"
    )
    val amount by animateFloatAsState(
        targetValue = if (waving && !still) 1f else 0f,
        animationSpec = tween(450),
        label = "waveAmount"
    )
    Canvas(modifier.fillMaxWidth().height(12.dp)) {
        val stroke = 4.dp.toPx()
        val half = stroke / 2
        val length = 28.dp.toPx()
        val height = 3.dp.toPx() * amount
        val middle = size.height / 2
        val p = progress().coerceIn(0f, 1f)
        val end = half + (size.width - stroke) * p

        fun y(x: Float) = middle + height * sin(x / length * TWO_PI - phase)

        val path = Path()
        path.moveTo(half, y(half))
        var x = half
        while (x < end) {
            x = minOf(end, x + 3f)
            path.lineTo(x, y(x))
        }
        drawPath(path, Accent, style = Stroke(stroke, cap = StrokeCap.Round))

        val gap = 8.dp.toPx()
        if (end + gap < size.width - half) {
            drawLine(
                Panel2,
                Offset(end + gap, middle),
                Offset(size.width - half, middle),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

/** Circular version of [WavyProgressBar]. */
@Composable
fun WavyRing(progress: () -> Float, waving: Boolean, color: Color, modifier: Modifier = Modifier) {
    val still = LocalMotion.current == MotionLevel.OFF
    val phase by rememberInfiniteTransition(label = "ring").animateFloat(
        initialValue = 0f,
        targetValue = TWO_PI,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
        label = "ringPhase"
    )
    val amount by animateFloatAsState(
        targetValue = if (waving && !still) 1f else 0f,
        animationSpec = tween(450),
        label = "ringAmount"
    )
    Canvas(modifier.size(28.dp)) {
        val stroke = 2.5.dp.toPx()
        val radius = size.minDimension / 2 - stroke - 1.dp.toPx()
        val wave = 1.3.dp.toPx() * amount
        // A sliver is always drawn, so a transfer that just started is still visible.
        val sweep = progress().coerceIn(0.06f, 1f) * TWO_PI

        val path = Path()
        var a = 0f
        var first = true
        while (true) {
            val r = radius + wave * sin(8f * a - phase)
            val x = center.x + r * cos(a - TWO_PI / 4)
            val y = center.y + r * sin(a - TWO_PI / 4)
            if (first) path.moveTo(x, y) else path.lineTo(x, y)
            first = false
            if (a >= sweep) break
            a = minOf(sweep, a + 0.08f)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))

        val gap = 0.45f
        if (sweep + gap * 2 < TWO_PI) {
            drawArc(
                color = Panel2,
                startAngle = Math.toDegrees((sweep + gap).toDouble()).toFloat() - 90f,
                sweepAngle = Math.toDegrees((TWO_PI - sweep - gap * 2).toDouble()).toFloat(),
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2, radius * 2),
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
        }
    }
}

/** Lobe count and depth of each shape the loader passes through. */
private val shapes = listOf(0 to 0f, 4 to 0.14f, 8 to 0.08f, 3 to 0.16f, 10 to 0.07f, 2 to 0.18f)

/** Draws one frame of the morph. The whole number of [t] picks the shape, the fraction blends to the next. */
fun DrawScope.drawMorph(t: Float, color: Color) {
    val index = floor(t).toInt().mod(shapes.size)
    val blend = FastOutSlowInEasing.transform(t - floor(t))
    val (lobesA, depthA) = shapes[index]
    val (lobesB, depthB) = shapes[(index + 1) % shapes.size]
    val radius = size.minDimension / 2
    val turn = t / shapes.size * TWO_PI

    val path = Path()
    val steps = 90
    for (i in 0..steps) {
        val a = i.toFloat() / steps * TWO_PI
        val ra = (1f + depthA * cos(lobesA * a)) / (1f + depthA)
        val rb = (1f + depthB * cos(lobesB * a)) / (1f + depthB)
        val r = radius * (ra + (rb - ra) * blend)
        val x = center.x + r * cos(a + turn)
        val y = center.y + r * sin(a + turn)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

/** A shape that keeps changing form while something loads. */
@Composable
fun MorphingLoader(modifier: Modifier = Modifier, size: Dp = 64.dp, color: Color = Accent) {
    val still = LocalMotion.current == MotionLevel.OFF
    val t by rememberInfiniteTransition(label = "morph").animateFloat(
        initialValue = 0f,
        targetValue = shapes.size.toFloat(),
        animationSpec = infiniteRepeatable(tween(shapes.size * 650, easing = LinearEasing)),
        label = "morphT"
    )
    Canvas(modifier.size(size)) { drawMorph(if (still) 1f else t, color) }
}
