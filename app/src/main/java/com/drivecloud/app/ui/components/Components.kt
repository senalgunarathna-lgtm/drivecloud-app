package com.drivecloud.app.ui.components

import androidx.compose.ui.composed
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Error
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.MotionLevel
import com.drivecloud.app.transfer.Transfer
import com.drivecloud.app.transfer.TransferState
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.AppBg
import com.drivecloud.app.ui.theme.AppBgDeep
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Line
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Look
import com.drivecloud.app.ui.theme.OnAccent
import com.drivecloud.app.ui.theme.Panel
import com.drivecloud.app.ui.theme.Panel2
import com.drivecloud.app.ui.theme.SurfaceHigh
import java.text.SimpleDateFormat
import kotlin.math.abs
import java.util.Date
import java.util.Locale

val LocalMotion = compositionLocalOf { MotionLevel.FULL }

fun motionDuration(level: MotionLevel, ms: Int): Int {
    val paced = (ms * Look.speed.factor).toInt()
    return when (level) {
        MotionLevel.FULL -> paced
        MotionLevel.REDUCED -> paced / 3
        MotionLevel.OFF -> 0
    }
}

@Composable
fun motionMs(ms: Int): Int = motionDuration(LocalMotion.current, ms)

@Composable
fun rememberTick(strong: Boolean = false): () -> Unit {
    val feel = rememberFeel()
    return remember(feel, strong) { { feel(if (strong) Feel.HOLD else Feel.TICK) } }
}

val AppBackground: Brush
    get() = Brush.verticalGradient(listOf(Look.colors.bgTop, AppBg, AppBgDeep))

data class DockItem(val label: String, val icon: ImageVector)

/** A glass capsule with every label showing; a soft pill slides to the selected tab. */
@Composable
fun FloatingDock(
    items: List<DockItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = CircleShape
    val haze = LocalHaze.current
    val tick = rememberTick()
    Box(
        modifier
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .frosted(shape, haze)
            .padding(5.dp)
    ) {
        BoxWithConstraints {
            val itemWidth = maxWidth / items.size
            val pillX by animateDpAsState(
                targetValue = itemWidth * selected,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
                label = "pill"
            )
            // The pill stretches while it travels and settles back into shape
            val stretch by animateDpAsState(
                targetValue = abs((itemWidth * selected - pillX).value).dp.coerceAtMost(28.dp),
                animationSpec = spring(stiffness = Spring.StiffnessHigh),
                label = "stretch"
            )
            Box(
                Modifier
                    .offset(x = pillX - stretch / 2)
                    .width(itemWidth + stretch)
                    .height(58.dp)
                    .clip(shape)
                    .background(Look.colors.barPill)
            )
            Row(Modifier.fillMaxWidth()) {
                items.forEachIndexed { index, item ->
                    DockButton(
                        item = item,
                        selected = index == selected,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (index != selected) tick()
                        onSelect(index)
                    }
                }
            }
        }
    }
}

@Composable
private fun DockButton(
    item: DockItem,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else if (selected) 1.08f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "scale"
    )
    val tint by animateColorAsState(
        targetValue = if (selected) Bright else Muted,
        animationSpec = tween(motionMs(220)),
        label = "tint"
    )
    Column(
        modifier
            .height(58.dp)
            .clip(CircleShape)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .size(23.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(item.label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun PressableCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    val feel = rememberFeel()
    Box(
        modifier
            .fillMaxWidth()
            .pressFeedback(source)
            .clip(shape)
            .background(Panel)
            .border(1.dp, Line, shape)
            .clickable(interactionSource = source, indication = null) {
                feel(Feel.CLICK)
                onClick()
            }
            .padding(16.dp)
    ) {
        content()
    }
}

fun Modifier.shimmer(): Modifier = composed {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -400f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
        label = "shimmerX"
    )
    background(
        Brush.linearGradient(
            colors = listOf(SurfaceHigh, Bright.copy(alpha = 0.18f), SurfaceHigh),
            start = Offset(x, 0f),
            end = Offset(x + 400f, 0f)
        )
    )
}

/** Status dot. The pulse is read in the draw phase, so the header doesn't rebuild every frame. */
@Composable
fun PulseDot(active: Boolean, modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "alpha"
    )
    Box(
        modifier
            .size(8.dp)
            .drawBehind {
                drawCircle(color = if (active) Accent.copy(alpha = pulse) else Muted)
            }
    )
}

private enum class BadgeState { IDLE, ACTIVE, DONE, FAILED }

@Composable
fun TransferBadge(transfer: Transfer?, idleIcon: ImageVector, modifier: Modifier = Modifier) {
    val state = when {
        transfer == null -> BadgeState.IDLE
        transfer.failed -> BadgeState.FAILED
        transfer.done -> BadgeState.DONE
        else -> BadgeState.ACTIVE
    }
    Crossfade(targetState = state, modifier = modifier, label = "badge") { s ->
        when (s) {
            BadgeState.IDLE -> Icon(idleIcon, null, tint = Muted, modifier = Modifier.size(22.dp))
            BadgeState.ACTIVE -> WavyRing(
                progress = { transfer?.progress ?: 0f },
                waving = transfer?.state == TransferState.RUNNING,
                color = Bright
            )
            BadgeState.DONE -> BounceCheck()
            BadgeState.FAILED -> Icon(Icons.Default.Error, null, tint = Color(0xFFFF8A80), modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun BounceCheck() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.4f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "bounce"
    )
    Icon(
        Icons.Default.Done,
        null,
        tint = Accent,
        modifier = Modifier
            .size(22.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    )
}

@Composable
fun ToastBanner(message: String?, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf("") }
    LaunchedEffect(message) {
        if (message != null) last = message
    }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier,
        enter = slideInVertically(tween(motionMs(280))) { it } + fadeIn(tween(motionMs(280))),
        exit = slideOutVertically(tween(motionMs(200))) { it } + fadeOut(tween(motionMs(200)))
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(Bright)
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Text(last, color = AppBg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
    }
}

/** "under a minute left", "12 min left" or "1 h 5 min left". */
fun timeLeft(seconds: Float): String {
    val minutes = (seconds / 60).toInt()
    return when {
        seconds < 60 -> "under a minute left"
        minutes < 60 -> "$minutes min left"
        else -> "${minutes / 60} h ${minutes % 60} min left"
    }
}

fun formatSize(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** Created once instead of once per row. Only used from the UI thread. */
private val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

fun formatDate(modifiedSeconds: Double): String =
    dateFormat.format(Date((modifiedSeconds * 1000).toLong()))