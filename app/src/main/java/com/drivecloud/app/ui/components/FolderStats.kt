package com.drivecloud.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.DriveStats
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted

private val VIDEO_EXT = setOf("mp4", "mov", "mkv", "avi", "m4v", "webm", "3gp")

fun isVideoFile(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in VIDEO_EXT

/** Summary tiles and a "what takes the most room" bar chart for the current folder. */
@Composable
fun FolderStats(stats: DriveStats, modifier: Modifier = Modifier) {
    val photoBytes = stats.photos
    val videoBytes = stats.videos
    val otherBytes = stats.audio + stats.documents + stats.other
    val totalBytes = photoBytes + videoBytes + otherBytes
    val maxBytes = maxOf(photoBytes, videoBytes, otherBytes, 1L)

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }

    val animatedFiles by animateIntAsState(
        if (shown) stats.files else 0, tween(motionMs(700)), label = "statFiles"
    )
    val animatedFolders by animateIntAsState(
        if (shown) stats.folders else 0, tween(motionMs(700)), label = "statFolders"
    )

    Column(
        modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(20.dp))
            .padding(16.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Files", animatedFiles.toString(), 0, shown, Modifier.weight(1f))
            StatTile("Folders", animatedFolders.toString(), 1, shown, Modifier.weight(1f))
            StatTile("Size", formatBytes(totalBytes), 2, shown, Modifier.weight(1f))
        }

        Spacer(Modifier.height(14.dp))
        Text("Counting everything inside its folders too", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))

        Row(
            Modifier.fillMaxWidth().height(130.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StorageBar("Photos", photoBytes, maxBytes, Accent, shown, 0, Modifier.weight(1f))
            StorageBar("Videos", videoBytes, maxBytes, Color(0xFF7FA6FF), shown, 1, Modifier.weight(1f))
            StorageBar("Other", otherBytes, maxBytes, Color(0xFFB8C7CB), shown, 2, Modifier.weight(1f))
        }
    }
}

/** Fades and rises in, one tile after another. Squeezes slightly while pressed. */
@Composable
private fun StatTile(label: String, value: String, index: Int, shown: Boolean, modifier: Modifier) {
    val enter by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(motionMs(420), delayMillis = index * 90),
        label = "tileIn$label"
    )
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.6f),
        label = "tilePress$label"
    )
    Column(
        modifier
            .graphicsLayer {
                alpha = enter
                translationY = (1f - enter) * 24f * density
                scaleX = press
                scaleY = press
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    }
                )
            }
            .clip(RoundedCornerShape(16.dp))
            .background(com.drivecloud.app.ui.theme.Look.colors.tile)
            .padding(10.dp)
    ) {
        Text(value, color = Bright, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun StorageBar(
    label: String,
    bytes: Long,
    max: Long,
    color: Color,
    shown: Boolean,
    index: Int,
    modifier: Modifier
) {
    val target = if (shown) bytes.toFloat() / max.toFloat() else 0f
    val fraction by animateFloatAsState(
        targetValue = target,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 200f),
        label = "bar$label"
    )
    val labelAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(motionMs(400), delayMillis = 300 + index * 90),
        label = "barLabel$label"
    )
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            formatBytes(bytes),
            color = Muted,
            fontSize = 11.sp,
            modifier = Modifier.graphicsLayer { alpha = labelAlpha }
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth(0.7f)
                .height((4 + 80 * fraction).dp)
                .clip(RoundedCornerShape(8.dp))
                .background(color)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            color = Bright,
            fontSize = 12.sp,
            modifier = Modifier.graphicsLayer { alpha = labelAlpha }
        )
    }
}

private fun formatBytes(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return if (i == 0) "$bytes B" else "%.1f %s".format(value, units[i])
}
