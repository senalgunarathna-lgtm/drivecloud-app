package com.drivecloud.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.MotionLevel
import com.drivecloud.app.ui.theme.Look
import kotlin.math.roundToInt

/** A rounded tile washed with its own color. */
@Composable
fun GradientTile(
    color: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val light = Look.colors.light
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(26.dp)
    val feel = rememberFeel()
    Column(
        modifier
            .pressFeedback(source, enabled = onClick != null)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(color.copy(alpha = if (light) 0.30f else 0.08f), color.copy(alpha = if (light) 0.55f else 0.38f))
                )
            )
            .border(1.dp, color.copy(alpha = if (light) 0.35f else 0.28f), shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = source, indication = null) {
                        feel(Feel.CLICK)
                        onClick()
                    }
                } else {
                    Modifier
                }
            )
            .padding(16.dp),
        content = content
    )
}

/** Icon and title along the top of a tile. */
@Composable
fun TileTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Look.colors.text, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            title,
            color = Look.colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * A ring of fine dashes that fills as [progress] rises. While [busy] the dashes travel round.
 */
@Composable
fun DottedRing(
    progress: Float,
    modifier: Modifier = Modifier,
    diameter: Dp = 160.dp,
    color: Color = Look.colors.text,
    busy: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val still = LocalMotion.current == MotionLevel.OFF
    val filled by animateFloatAsState(
        progress.coerceIn(0f, 1f), tween(motionMs(900)), label = "dotted"
    )
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val entry by animateFloatAsState(if (shown) 1f else 0f, tween(motionMs(900)), label = "dottedIn")
    val travel = if (busy && !still) {
        val moving by rememberInfiniteTransition(label = "ringTravel").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "travel"
        )
        moving
    } else {
        0f
    }

    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 3.dp.toPx()
            val inset = width * 2
            val corner = Offset(inset, inset)
            val area = Size(size.width - inset * 2, size.height - inset * 2)
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), travel * 18f)
            drawArc(color.copy(alpha = 0.22f), 0f, 360f, false, corner, area, style = Stroke(width))
            drawArc(
                color, -90f, 360f * filled * entry, false, corner, area,
                style = Stroke(width * 1.6f, cap = StrokeCap.Round, pathEffect = dash)
            )
        }
        content()
    }
}

/** A row of small segments, lit from the left in proportion to [fraction]. */
@Composable
fun SegmentBar(fraction: Float, color: Color, modifier: Modifier = Modifier, segments: Int = 20) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val lit by animateFloatAsState(
        if (shown) fraction.coerceIn(0f, 1f) * segments else 0f,
        spring(dampingRatio = 0.9f, stiffness = 60f),
        label = "segments"
    )
    val off = Look.colors.text.copy(alpha = 0.25f)
    Canvas(modifier.fillMaxWidth().height(14.dp)) {
        val gap = 3.dp.toPx()
        val each = (size.width - gap * (segments - 1)) / segments
        val on = lit.roundToInt()
        repeat(segments) {
            drawRoundRect(
                if (it < on) color else off,
                topLeft = Offset(it * (each + gap), 0f),
                size = Size(each, size.height),
                cornerRadius = CornerRadius(each / 2, each / 2)
            )
        }
    }
}

/** Grey placeholder rows with a passing shine, shown while a folder loads. */
@Composable
fun SkeletonList(rows: Int = 6, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(rows) { index ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).shimmer())
                Spacer(Modifier.width(14.dp))
                Column {
                    // Lines of different lengths look more like real names
                    Box(
                        Modifier.fillMaxWidth(0.55f + 0.08f * (index % 4)).height(13.dp)
                            .clip(RoundedCornerShape(6.dp)).shimmer()
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(0.34f).height(10.dp).clip(RoundedCornerShape(5.dp)).shimmer())
                }
            }
        }
    }
}
