package com.drivecloud.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.drivecloud.app.ui.theme.Look
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** A card, in the same surface and bright top edge as the bottom bar. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(22.dp)): Modifier {
    val c = Look.colors
    return this
        .clip(shape)
        .background(c.barSolid)
        .border(1.dp, Brush.verticalGradient(listOf(c.barEdge, c.barEdge.copy(alpha = 0.06f))), shape)
}

/** The content behind the dock, which the dock blurs. */
val LocalHaze = compositionLocalOf<HazeState?> { null }

/**
 * A floating bar. With blur on, whatever scrolls underneath shows through frosted;
 * with it off, or where there is nothing to blur, the bar is simply solid.
 */
fun Modifier.frosted(shape: Shape, haze: HazeState?): Modifier {
    val c = Look.colors
    val clipped = this.clip(shape)
    val filled = if (Look.blur && haze != null) {
        clipped.hazeEffect(
            state = haze,
            style = HazeStyle(
                backgroundColor = c.bg,
                tint = HazeTint(c.barTint),
                blurRadius = 24.dp,
                noiseFactor = 0f,
                fallbackTint = HazeTint(c.barSolid)
            )
        )
    } else {
        clipped.background(c.barSolid)
    }
    // A brighter top edge catches the light like real glass
    return filled.border(1.dp, Brush.verticalGradient(listOf(c.barEdge, c.barEdge.copy(alpha = 0.06f))), shape)
}

/** The dock's look for buttons: its solid fill and bright top edge. */
fun Modifier.barStyle(shape: Shape): Modifier {
    val c = Look.colors
    return this
        .clip(shape)
        .background(c.barSolid)
        .border(1.dp, Brush.verticalGradient(listOf(c.barEdge, c.barEdge.copy(alpha = 0.08f))), shape)
}

/**
 * Lets a scrolling list melt away at its top and bottom instead of being cut off.
 * The fade follows a smootherstep curve, so it has no visible starting line.
 */
fun Modifier.fadingEdges(top: Dp = 14.dp, bottom: Dp = 0.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        fun stops(reverse: Boolean) = Array(9) { i ->
            val t = i / 8f
            val eased = t * t * t * (t * (t * 6 - 15) + 10)
            t to Color.Black.copy(alpha = if (reverse) 1f - eased else eased)
        }
        val h = size.height
        if (top > 0.dp && h > 0) {
            drawRect(
                Brush.verticalGradient(*stops(false), endY = top.toPx()),
                size = size.copy(height = top.toPx()),
                blendMode = BlendMode.DstIn
            )
        }
        if (bottom > 0.dp && h > 0) {
            val start = h - bottom.toPx()
            drawRect(
                Brush.verticalGradient(*stops(true), startY = start, endY = h),
                topLeft = androidx.compose.ui.geometry.Offset(0f, start),
                size = size.copy(height = bottom.toPx()),
                blendMode = BlendMode.DstIn
            )
        }
    }
