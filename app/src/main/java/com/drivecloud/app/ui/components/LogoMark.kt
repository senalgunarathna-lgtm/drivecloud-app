package com.drivecloud.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.drivecloud.app.R
import kotlinx.coroutines.launch

/**
 * The real app icon, so the logo on screen is the same as the one on the home screen.
 * Tapped, it squeezes, turns once like a disk and settles back.
 */
@Composable
fun LogoMark(modifier: Modifier = Modifier, size: Dp = 52.dp) {
    val turn = remember { Animatable(0f) }
    val press = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val feel = rememberFeel()
    val spinMs = motionMs(700)

    Image(
        painter = painterResource(R.drawable.logo_icon),
        contentDescription = "Drive Cloud",
        modifier = modifier
            .size(size)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(size * 0.22f))
            .semantics { contentDescription = "Drive Cloud" }
            .graphicsLayer {
                scaleX = press.value
                scaleY = press.value
                rotationZ = turn.value
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (turn.isRunning) return@clickable
                feel(Feel.CLICK)
                scope.launch {
                    press.animateTo(0.9f, tween(90))
                    press.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow))
                }
                scope.launch {
                    turn.snapTo(0f)
                    turn.animateTo(360f, tween(spinMs))
                    turn.snapTo(0f)
                }
            }
    )
}
