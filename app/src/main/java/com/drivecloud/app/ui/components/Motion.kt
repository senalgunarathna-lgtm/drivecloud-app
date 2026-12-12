package com.drivecloud.app.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.MotionLevel
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Muted
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val PressSpring: FiniteAnimationSpec<Float> =
    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)

private const val AXIS_DURATION = 300
private val AxisScale: FiniteAnimationSpec<Float> = tween(AXIS_DURATION, easing = FastOutSlowInEasing)
private val AxisFadeIn: EnterTransition =
    fadeIn(tween(AXIS_DURATION - 90, delayMillis = 90, easing = LinearOutSlowInEasing))
private val AxisFadeOut: ExitTransition =
    fadeOut(tween(90, easing = FastOutLinearInEasing))

@Composable
fun Modifier.pressFeedback(source: InteractionSource, enabled: Boolean = true): Modifier {
    val pressed by source.collectIsPressedAsState()
    val progress by animateFloatAsState(
        targetValue = if (enabled && pressed) 1f else 0f,
        animationSpec = PressSpring,
        label = "press"
    )
    return graphicsLayer {
        val s = 1f - 0.04f * progress
        scaleX = s
        scaleY = s
    }
}

private val FolderSlide: FiniteAnimationSpec<IntOffset> =
    tween(340, easing = FastOutSlowInEasing)
private val FolderFadeIn: FiniteAnimationSpec<Float> =
    tween(260, delayMillis = 60, easing = LinearOutSlowInEasing)
private val FolderFadeOut: FiniteAnimationSpec<Float> =
    tween(180, easing = FastOutLinearInEasing)

/** Going deeper slides the new folder in from the right; going back slides it in from the left. */
fun folderEnter(deeper: Boolean): EnterTransition =
    slideInHorizontally(FolderSlide) { if (deeper) it / 5 else -it / 5 } + fadeIn(FolderFadeIn)

fun folderExit(deeper: Boolean): ExitTransition =
    slideOutHorizontally(FolderSlide) { if (deeper) -it / 5 else it / 5 } + fadeOut(FolderFadeOut)

@Composable
fun LoadingPattern(message: String = "Connecting to your PCâ€¦") {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MorphingLoader()
            Spacer(Modifier.height(18.dp))
            Text(message, color = Muted, fontSize = 14.sp)
        }
    }
}
