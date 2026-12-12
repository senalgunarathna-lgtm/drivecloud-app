package com.drivecloud.app.ui.components

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.MotionLevel
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.AppBg
import com.drivecloud.app.ui.theme.Bright
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun CountUpText(
    target: Long,
    format: (Long) -> String,
    color: Color = Bright,
    sizeSp: Int = 14,
    weight: FontWeight = FontWeight.Normal
) {
    val motion = LocalMotion.current
    val anim = remember { Animatable(0f) }
    LaunchedEffect(target, motion) {
        if (motion == MotionLevel.OFF) {
            anim.snapTo(target.toFloat())
        } else {
            anim.animateTo(target.toFloat(), tween(motionDuration(motion, 700)))
        }
    }
    Text(format(anim.value.toLong()), color = color, fontSize = sizeSp.sp, fontWeight = weight)
}

@Composable
fun GlowBackground(modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val t by rememberInfiniteTransition(label = "glow").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(18000, easing = LinearEasing)),
        label = "glowT"
    )
    if (motion == MotionLevel.FULL) {
        Box(
            modifier
                .fillMaxSize()
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    val c1 = Offset(w * (0.5f + 0.28f * cos(t)), h * (0.22f + 0.06f * sin(t)))
                    val c2 = Offset(w * (0.5f + 0.3f * sin(t * 0.7f)), h * (0.78f + 0.06f * cos(t * 0.7f)))
                    drawRect(
                        Brush.radialGradient(
                            listOf(Accent.copy(alpha = 0.16f), Color.Transparent),
                            center = c1,
                            radius = w * 0.75f
                        )
                    )
                    drawRect(
                        Brush.radialGradient(
                            listOf(Color(0xFF3A6E7E).copy(alpha = 0.18f), Color.Transparent),
                            center = c2,
                            radius = w * 0.65f
                        )
                    )
                }
        )
    }
}

@Composable
fun SwipeActions(
    rightLabel: String,
    leftLabel: String,
    onSwipeRight: () -> Unit,
    onSwipeLeft: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    val threshold = 140f
    val feel = rememberFeel()
    // A tap when the swipe has gone far enough to act
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { abs(dx.value) > threshold }.collect { far ->
            if (far && !armed) feel(Feel.HOLD)
            armed = far
        }
    }

    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
        Row(
            Modifier.matchParentSize().padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(rightLabel, color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(leftLabel, color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        Box(
            Modifier
                .offset { IntOffset(dx.value.roundToInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val v = dx.value
                            scope.launch {
                                when {
                                    v > threshold -> {
                                        dx.animateTo(0f, spring())
                                        onSwipeRight()
                                    }
                                    v < -threshold -> {
                                        dx.animateTo(0f, spring())
                                        onSwipeLeft()
                                    }
                                    else -> dx.animateTo(0f, spring(dampingRatio = 0.5f))
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch { dx.animateTo(0f, spring()) }
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            scope.launch { dx.snapTo(dx.value + amount) }
                        }
                    )
                }
        ) {
            content()
        }
    }
}

/**
 * Flying download icon. Its position and fade are read in the layout and draw phases,
 * so the animation no longer rebuilds the whole screen each frame.
 * Still flies up and away; the into-the-dock path comes in the feature batch.
 */
@Composable
fun FlyingIcon(trigger: Int, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val progress = remember { Animatable(1f) }

    LaunchedEffect(trigger) {
        if (trigger > 0 && motion != MotionLevel.OFF) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(motionDuration(motion, 700), easing = FastOutSlowInEasing))
        }
    }

    // Recomposes only when the flight starts or ends, not on every frame.
    val finished by remember { derivedStateOf { progress.value >= 1f } }
    if (!finished) {
        val travelX = with(density) { -110.dp.toPx() }
        val travelY = with(density) { -340.dp.toPx() }
        val arc = with(density) { 90.dp.toPx() }

        Box(
            modifier
                .fillMaxSize()
                .padding(bottom = 56.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                Modifier
                    .offset {
                        val v = progress.value
                        IntOffset(
                            (travelX * v).roundToInt(),
                            (travelY * (1f - v) - sin(v * PI.toFloat()) * arc).roundToInt()
                        )
                    }
                    .size(40.dp)
                    .graphicsLayer {
                        val v = progress.value
                        alpha = if (v > 0.8f) ((1f - v) / 0.2f).coerceIn(0f, 1f) else 1f
                        scaleX = 1f - 0.5f * v
                        scaleY = 1f - 0.5f * v
                    }
                    .clip(CircleShape)
                    .background(Accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = AppBg,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

fun playDoneCue() {
    try {
        val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 50)
        tone.startTone(ToneGenerator.TONE_PROP_ACK, 120)
        Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 300)
    } catch (e: Exception) {
        // Sound is optional
    }
}