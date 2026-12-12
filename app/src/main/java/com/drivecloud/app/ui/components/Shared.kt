@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.drivecloud.app.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The app-wide scope that lets a card or photo move between two screens. */
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }

/** A folder row that grows into the folder's page, and shrinks back on the way out. */
@Composable
fun Modifier.folderContainer(path: String, visibility: AnimatedVisibilityScope): Modifier {
    val scope = LocalSharedScope.current ?: return this
    val duration = motionMs(380)
    return with(scope) {
        this@folderContainer.sharedBounds(
            rememberSharedContentState("folder:$path"),
            visibility,
            boundsTransform = { _, _ -> tween(duration, easing = FastOutSlowInEasing) },
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(20.dp))
        )
    }
}

/** The thumbnail end of the photo transition. [visible] is false while the viewer shows this photo. */
@Composable
fun Modifier.photoThumb(path: String, visible: Boolean): Modifier {
    val scope = LocalSharedScope.current ?: return this
    val duration = motionMs(360)
    return with(scope) {
        this@photoThumb.sharedElementWithCallerManagedVisibility(
            rememberSharedContentState("photo:$path"),
            visible,
            boundsTransform = { _, _ -> tween(duration, easing = FastOutSlowInEasing) },
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(14.dp))
        )
    }
}

/** The full-screen end of the photo transition. */
@Composable
fun Modifier.photoFull(path: String, visibility: AnimatedVisibilityScope): Modifier {
    val scope = LocalSharedScope.current ?: return this
    val duration = motionMs(360)
    return with(scope) {
        this@photoFull.sharedElement(
            rememberSharedContentState("photo:$path"),
            visibility,
            boundsTransform = { _, _ -> tween(duration, easing = FastOutSlowInEasing) }
        )
    }
}
