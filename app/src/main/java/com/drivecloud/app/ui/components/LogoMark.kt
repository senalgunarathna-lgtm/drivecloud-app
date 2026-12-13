package com.drivecloud.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.drivecloud.app.ui.theme.Accent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin

/**
 * The hard drive logo, drawn so that it can work like one. Tapped, the platter spins up and
 * coasts to a stop, the read arm seeks across it, and the drive light flickers.
 */
@Composable
fun LogoMark(modifier: Modifier = Modifier, size: Dp = 52.dp) {
    val platter = remember { Animatable(0f) }  // degrees turned
    val arm = remember { Animatable(0f) }      // degrees from rest, towards the middle of the disk
    val busy = remember { Animatable(0f) }     // 0 at rest, 1 while working
    val press = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val feel = rememberFeel()
    val accent = Accent
    val run = motionMs(2600)

    Canvas(
        modifier
            .size(size)
            .semantics { contentDescription = "Drive Cloud" }
            .graphicsLayer {
                scaleX = press.value
                scaleY = press.value
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (platter.isRunning || run == 0) return@clickable
                feel(Feel.CLICK)
                scope.launch {
                    press.animateTo(0.9f, tween(90))
                    press.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow))
                }
                scope.launch {
                    // quick spin-up, long coast down, as a real platter does
                    platter.animateTo(platter.value + 1800f, tween(run, easing = CubicBezierEasing(0.3f, 0f, 0.1f, 1f)))
                }
                scope.launch {
                    busy.animateTo(1f, tween(200))
                    delay(run - 700L)
                    busy.animateTo(0f, tween(500))
                }
                scope.launch {
                    delay(run / 8L)
                    for ((angle, time) in listOf(27f to 260, 12f to 150, 34f to 190, 20f to 130, 30f to 150)) {
                        arm.animateTo(angle, tween(time * run / 2600))
                        feel(Feel.TICK)
                        delay(90L * run / 2600)
                    }
                    arm.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 180f))
                }
            }
    ) {
        val w = this.size.width
        fun at(x: Float, y: Float) = Offset(w * x, w * y)
        val working = busy.value

        // the case
        drawRoundRect(
            Brush.verticalGradient(listOf(Color(0xFF6E7175), Color(0xFF34373B))),
            size = Size(w, w), cornerRadius = CornerRadius(w * 0.22f)
        )
        drawRoundRect(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.4f), Color.White.copy(alpha = 0.04f))),
            size = Size(w, w), cornerRadius = CornerRadius(w * 0.22f), style = Stroke(1.dp.toPx())
        )
        for ((x, y) in listOf(0.13f to 0.13f, 0.87f to 0.13f)) {
            drawCircle(Color(0xFF9CA0A5), w * 0.04f, at(x, y))
            drawCircle(Color(0xFF3A3D41), w * 0.018f, at(x, y))
        }

        // the platter: its shine turns with it, which is what makes the spinning visible
        val middle = at(0.52f, 0.42f)
        val radius = w * 0.34f
        drawCircle(Color(0xFF24272A), radius + w * 0.025f, middle)
        drawCircle(Brush.radialGradient(listOf(Color(0xFFF4F6F8), Color(0xFFADB2B8)), middle, radius), radius, middle)
        rotate(platter.value, middle) {
            drawCircle(
                Brush.sweepGradient(
                    0f to Color.Transparent, 0.08f to Color.White.copy(alpha = 0.95f), 0.17f to Color.Transparent,
                    0.34f to Color(0x33475569), 0.5f to Color.Transparent, 0.58f to Color.White.copy(alpha = 0.95f),
                    0.67f to Color.Transparent, 0.84f to Color(0x33475569), 1f to Color.Transparent,
                    center = middle
                ),
                radius, middle
            )
        }
        for (ring in listOf(0.82f, 0.6f)) {
            drawCircle(Color(0x22000000), radius * ring, middle, style = Stroke(0.6.dp.toPx()))
        }
        if (working > 0f) {
            drawCircle(accent.copy(alpha = 0.75f * working), radius + w * 0.012f, middle, style = Stroke(1.6.dp.toPx()))
        }
        drawCircle(Color(0xFF8B9096), radius * 0.30f, middle)
        drawCircle(Color(0xFFE8EAEC), radius * 0.21f, middle)
        rotate(platter.value, middle) {
            drawCircle(Color(0xFF55595E), radius * 0.05f, middle + Offset(radius * 0.12f, 0f))
        }

        // the read arm, pivoting at the bottom left and reaching over the disk
        val pivot = at(0.22f, 0.76f)
        rotate(-arm.value, pivot) {
            val head = at(0.40f, 0.60f)
            drawLine(Color(0x55000000), pivot + at(0.012f, 0.018f), head + at(0.012f, 0.018f), w * 0.075f, StrokeCap.Round)
            drawLine(Color(0xFFD9DCDF), pivot, head, w * 0.065f, StrokeCap.Round)
            drawCircle(Color(0xFF3A3D41), w * 0.038f, head)
        }
        drawCircle(Color(0xFFC3C7CB), w * 0.085f, pivot)
        drawCircle(Color(0xFF4A4E52), w * 0.035f, pivot)

        // the slot along the bottom, and the drive light
        drawRoundRect(Color(0xFF9CA0A5), at(0.3f, 0.855f), Size(w * 0.4f, w * 0.055f), CornerRadius(w * 0.03f))
        val blink = if (working > 0f) 0.55f + 0.45f * sin(platter.value / 23f) else 0f
        drawCircle(Color(0xFF2A2D30), w * 0.033f, at(0.85f, 0.84f))
        drawCircle(accent.copy(alpha = (0.35f + blink * working).coerceIn(0f, 1f)), w * 0.022f, at(0.85f, 0.84f))
    }
}
