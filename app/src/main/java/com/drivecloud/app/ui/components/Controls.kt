package com.drivecloud.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Look
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent

/*
 * Buttons, chips and switches in one style: the bottom bar's. The same solid surface with a bright
 * top edge, fully round, a small squeeze with a soft spring when pressed, and a touch you can feel.
 * Screens import these under Material's names, so they read like ordinary Compose.
 */

/** The squeeze every control shares. */
@Composable
private fun squeeze(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow),
        label = "squeeze"
    )
    return scale
}

@Composable
private fun Pill(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    fill: Color,
    content: Color,
    edge: Boolean,
    feelAs: Feel,
    padding: PaddingValues,
    body: @Composable RowScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val scale = squeeze(source)
    val feel = rememberFeel()
    val c = Look.colors
    Row(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(fill)
            .border(
                1.dp,
                Brush.verticalGradient(
                    if (edge) listOf(c.barEdge, c.barEdge.copy(alpha = 0.06f))
                    else listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.05f))
                ),
                shape
            )
            .clickable(source, indication = null, enabled = enabled, role = Role.Button) {
                feel(feelAs)
                onClick()
            }
            .defaultMinSize(minHeight = 40.dp)
            .padding(padding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(
            LocalContentColor provides content,
            LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(color = content)
        ) { body() }
    }
}

/** The main action on a screen: filled with the accent color. */
@Composable
fun DcButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
    shape: Shape = CircleShape,
    content: @Composable RowScope.() -> Unit
) = Pill(
    onClick, modifier, enabled, shape, colors.containerColor, colors.contentColor, false, Feel.CLICK,
    PaddingValues(horizontal = 22.dp, vertical = 10.dp), content
)

/** Every other button: the bar's own surface. */
@Composable
fun DcOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) = Pill(
    onClick, modifier, enabled, CircleShape, Look.colors.barSolid, Bright, true, Feel.CLICK,
    PaddingValues(horizontal = 20.dp, vertical = 10.dp), content
)

/** The quiet button, for dialogs and small links. */
@Composable
fun DcTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) = Pill(
    onClick, modifier, enabled, CircleShape, Look.colors.barPill.copy(alpha = 0.07f), Accent, true, Feel.CLICK,
    PaddingValues(horizontal = 16.dp, vertical = 8.dp), content
)

/** A choice: lights up with the accent when chosen. */
@Composable
fun DcFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val fill by animateColorAsState(if (selected) Accent else Look.colors.barSolid, spring(), label = "fill")
    val text by animateColorAsState(if (selected) OnAccent else Bright, spring(), label = "text")
    Pill(
        onClick, modifier.padding(vertical = 4.dp), enabled, CircleShape, fill, text, !selected, Feel.TICK,
        PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    ) { label() }
}

/** On or off, with a thumb that springs across. */
@Composable
fun DcSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val feel = rememberFeel()
    val c = Look.colors
    val bounce = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.6f, stiffness = 500f)
    val x by animateDpAsState(if (checked) 24.dp else 3.dp, bounce, label = "thumb")
    val width by animateDpAsState(if (pressed) 28.dp else 22.dp, bounce, label = "stretch")
    val track by animateColorAsState(if (checked) Accent else c.barSolid, spring(), label = "track")
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .size(width = 50.dp, height = 30.dp)
            .clip(CircleShape)
            .background(track)
            .border(1.dp, c.barEdge, CircleShape)
            .clickable(source, indication = null, enabled = enabled && onCheckedChange != null, role = Role.Switch) {
                feel(if (checked) Feel.SWITCH_OFF else Feel.SWITCH_ON)
                onCheckedChange?.invoke(!checked)
            }
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                // while stretched, the thumb still stays inside the track
                .offset(x = if (checked) x - (width - 22.dp) else x)
                .size(width = width, height = 22.dp)
                .clip(CircleShape)
                .background(if (checked) OnAccent else Muted)
        )
    }
}
