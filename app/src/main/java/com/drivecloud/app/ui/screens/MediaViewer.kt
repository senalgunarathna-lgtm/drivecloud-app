package com.drivecloud.app.ui.screens

import com.drivecloud.app.ui.components.ViewerActions
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.core.animate
import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.Feel
import com.drivecloud.app.ui.components.MorphingLoader
import com.drivecloud.app.ui.components.rememberFeel
import com.drivecloud.app.ui.components.photoFull
import com.drivecloud.app.ui.components.rememberRemoteImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The average color of a picture, darkened so that the photo still stands out on it. */
private fun deepShade(picture: ImageBitmap): Color {
    val small = Bitmap.createScaledBitmap(picture.asAndroidBitmap(), 8, 8, true)
    val pixels = IntArray(64).also { small.getPixels(it, 0, 8, 0, 0, 8, 8) }
    fun average(channel: (Int) -> Int) = pixels.sumOf(channel) / 64f / 255f * 0.45f
    return Color(
        average(android.graphics.Color::red),
        average(android.graphics.Color::green),
        average(android.graphics.Color::blue)
    )
}

/**
 * Full-screen photo viewer. Pinch or double-tap to zoom, swipe sideways to change photo,
 * swipe down or use the back gesture to close.
 */
@Composable
fun MediaViewer(
    vm: CloudViewModel,
    state: ViewerState,
    visibility: AnimatedVisibilityScope,
    onDismiss: () -> Unit
) {
    val photos = state.photos
    val pager = rememberPagerState(initialPage = state.start, pageCount = { photos.size })
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var back by remember { mutableFloatStateOf(0f) }
    val animScale by animateFloatAsState(targetValue = scale, label = "zoom")

    val feel = rememberFeel()

    // Reset zoom when the photo changes, and tell the list which thumbnail to fly back to
    LaunchedEffect(pager.currentPage) {
        if (pager.currentPage != state.start || state.current != photos[state.start].path) feel(Feel.TICK)
        scale = 1f
        offset = Offset.Zero
        state.current = photos[pager.currentPage].path
    }

    PredictiveBackHandler(enabled = vm.viewer != null) { events ->
        try {
            events.collect { back = it.progress }
            onDismiss()
        } catch (e: CancellationException) {
            scope.launch { animate(back, 0f) { value, _ -> back = value } }
            throw e
        }
    }

    // The backdrop takes a deep shade of the photo being shown
    val shownPath = photos[pager.currentPage].path
    val shownThumb = rememberRemoteImage(
        key = vm.imageKey("thumb", shownPath), sample = vm.prefs.thumbQuality.sample
    ) { vm.thumbAt(shownPath) }
    val shade = remember(shownThumb) { shownThumb?.let { deepShade(it) } ?: Color.Black }
    val tint by animateColorAsState(shade, tween(450), label = "tint")

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 1f - (dragY / 900f).coerceIn(0f, 0.85f) - back * 0.4f }
                .background(Brush.verticalGradient(listOf(tint, Color.Black)))
        )

        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = scale <= 1.01f
        ) { page ->
            val photo = photos[page]
            val thumb = rememberRemoteImage(key = vm.imageKey("thumb", photo.path), sample = vm.prefs.thumbQuality.sample) {
                vm.thumbAt(photo.path)
            }
            val full = rememberRemoteImage(key = vm.imageKey("full", photo.path), sample = 2) {
                vm.fullImageAt(photo.path)
            }
            // The thumbnail stands in until the full photo arrives
            val bitmap = full ?: thumb

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(page) {
                        detectTapGestures(
                            onDoubleTap = {
                                feel(Feel.CLICK)
                                scale = if (scale > 1f) 1f else 2.5f
                                offset = Offset.Zero
                            }
                        )
                    }
                    .pointerInput(page) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var total = Offset.Zero
                            var decided = false
                            var closing = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val fingers = event.changes.count { it.pressed }
                                if (fingers == 0) break
                                val pan = event.calculatePan()
                                if (!closing && (fingers > 1 || scale > 1f)) {
                                    decided = true
                                    scale = (scale * event.calculateZoom()).coerceIn(1f, 4f)
                                    offset = if (scale > 1f) offset + pan else Offset.Zero
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                } else {
                                    total += pan
                                    if (!decided && total.getDistance() > viewConfiguration.touchSlop) {
                                        decided = true
                                        closing = total.y > abs(total.x)
                                    }
                                    // Sideways drags are left alone for the pager
                                    if (closing) {
                                        dragY = total.y.coerceAtLeast(0f)
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                }
                            }
                            if (closing) {
                                if (dragY > 140.dp.toPx()) {
                                    onDismiss()
                                } else {
                                    scope.launch { animate(dragY, 0f) { value, _ -> dragY = value } }
                                }
                            }
                        }
                    }
                    .padding((dragY / 12f).coerceAtMost(60f).dp / 2 + (back * 36f).dp),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    val shared = if (page == pager.currentPage && scale <= 1f) {
                        Modifier.photoFull(photo.path, visibility)
                    } else {
                        Modifier
                    }
                    Image(
                        bitmap = bitmap,
                        contentDescription = photo.name,
                        modifier = Modifier
                            .offset { IntOffset(0, dragY.roundToInt()) }
                            .then(shared)
                            .aspectRatio(bitmap.width.toFloat() / bitmap.height)
                            .graphicsLayer {
                                scaleX = animScale
                                scaleY = animScale
                                translationX = offset.x
                                translationY = offset.y
                            },
                        contentScale = ContentScale.Crop
                    )
                } else {
                    MorphingLoader()
                }
            }
        }

        Row(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onDismiss) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "Close", tint = Color.White)
            }
            Text(
                text = photos.getOrNull(pager.currentPage)?.name ?: "",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text("${pager.currentPage + 1}/${photos.size}", color = Color(0xFFB4C2C6), fontSize = 12.sp)
            photos.getOrNull(pager.currentPage)?.let { ViewerActions(vm, it.path) }
        }
    }
}
