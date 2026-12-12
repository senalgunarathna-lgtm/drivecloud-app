package com.drivecloud.app.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.drivecloud.app.ui.HapticLevel

val LocalHapticLevel = compositionLocalOf { HapticLevel.FULL }

/** What just happened, so that each kind of thing feels different. */
enum class Feel {
    /** Moving a selection: tabs, chips, pages. */
    TICK,
    /** Pressing something. */
    CLICK,
    SWITCH_ON,
    SWITCH_OFF,
    /** Press and hold, or a pull that is far enough. */
    HOLD,
    SUCCESS,
    ERROR,
    /** Something that removes or can't be taken back. */
    HEAVY
}

/** The few that are still felt on "Light". */
private val essential = setOf(Feel.HOLD, Feel.SUCCESS, Feel.ERROR, Feel.HEAVY, Feel.SWITCH_ON, Feel.SWITCH_OFF)

fun View.feel(kind: Feel, level: HapticLevel) {
    if (level == HapticLevel.OFF || level == HapticLevel.LIGHT && kind !in essential) return
    val constant = when (kind) {
        Feel.TICK -> HapticFeedbackConstants.CLOCK_TICK
        Feel.CLICK -> HapticFeedbackConstants.VIRTUAL_KEY
        Feel.SWITCH_ON ->
            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.CLOCK_TICK
        Feel.SWITCH_OFF ->
            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_OFF else HapticFeedbackConstants.CLOCK_TICK
        Feel.HOLD, Feel.HEAVY -> HapticFeedbackConstants.LONG_PRESS
        Feel.SUCCESS ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        Feel.ERROR ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
    }
    performHapticFeedback(constant)
}

@Composable
fun rememberFeel(): (Feel) -> Unit {
    val view = LocalView.current
    val level = LocalHapticLevel.current
    return remember(view, level) { { kind: Feel -> view.feel(kind, level) } }
}
