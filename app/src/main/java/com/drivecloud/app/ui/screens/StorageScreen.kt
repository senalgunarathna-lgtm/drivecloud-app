package com.drivecloud.app.ui.screens

import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.DriveStats
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Panel2

private data class Slice(val label: String, val bytes: Long, val color: Color)

/** Storage tab: the whole drive, its biggest files, the current folder, trash and activity. */
@Composable
fun StorageScreen(vm: CloudViewModel) {
    var round by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var stats by remember(vm.server.id, vm.server.drive) { mutableStateOf<DriveStats?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    var folder by remember(vm.server.id, vm.server.drive, vm.path) { mutableStateOf<DriveStats?>(null) }
    LaunchedEffect(round, vm.path, vm.server.id, vm.server.drive, vm.online) {
        if (vm.path.isNotEmpty()) {
            vm.load { it.stats(fresh = round > 0, path = vm.path) }.onSuccess { folder = it }
        }
    }

    LaunchedEffect(round, vm.server.id, vm.server.drive, vm.online) {
        loading = true
        vm.load { it.stats(fresh = round > 0) }
            .onSuccess { stats = it; error = null }
            .onFailure { error = it.message ?: "Can't reach your PC" }
        loading = false
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 190.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Storage",
                style = MaterialTheme.typography.headlineMedium,
                color = Bright,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { round++ }, enabled = !loading) {
                Icon(Icons.Default.Refresh, contentDescription = "Count again", tint = Bright)
            }
        }

        val current = stats
        when {
            current != null -> DriveCard(current)
            loading -> Box(Modifier.fillMaxWidth().height(260.dp)) { LoadingPattern("Measuring the drive…") }
            else -> Text(error ?: "No numbers yet.", color = Muted)
        }

        if (vm.server.canWrite) {
            if (vm.server.canWrite) {
                InfoRow(
                    Icons.Default.CleaningServices, "Clean up", "Find duplicates and free space",
                    onClick = { vm.page = Page.CLEAN }
                )
            }
            InfoRow(Icons.Default.Delete, "Trash", "Put deleted files back", onClick = { vm.page = Page.TRASH })
            InfoRow(Icons.Default.History, "Activity", "Who uploaded and changed what", onClick = { vm.page = Page.ACTIVITY })
        }

        if (current != null && current.largest.isNotEmpty()) {
            Text("Biggest files", color = Bright, fontWeight = FontWeight.SemiBold)
            current.largest.take(10).forEach { file ->
                InfoRow(
                    icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                    title = file.path.substringAfterLast('/'),
                    detail = "${formatSize(file.size)} · ${file.path.substringBeforeLast('/', "Drive")}",
                    onClick = { vm.openPath(file.path.substringBeforeLast('/', "")) }
                )
            }
        }

        // At the top of the drive the ring above already says it all
        val inFolder = folder
        if (vm.path.isNotEmpty() && inFolder != null) {
            Text("This folder: ${vm.path}", color = Bright, fontWeight = FontWeight.SemiBold)
            FolderStats(inFolder)
        }
    }
}

/** Ring of what the space is used by, with free space left dark. */
@Composable
private fun DriveCard(stats: DriveStats) {
    val used = (stats.total - stats.free).coerceAtLeast(0)
    val counted = stats.photos + stats.videos + stats.audio + stats.documents + stats.other
    val slices = listOf(
        Slice("Videos", stats.videos, Color(0xFF7FA6FF)),
        Slice("Photos", stats.photos, Accent),
        Slice("Music", stats.audio, Color(0xFFB794F6)),
        Slice("Documents", stats.documents, Color(0xFF6EE7A0)),
        Slice("Other", stats.other + (used - counted).coerceAtLeast(0), Color(0xFFB8C7CB))
    ).filter { it.bytes > 0 }

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val sweep by animateFloatAsState(if (shown) 1f else 0f, tween(motionMs(900)), label = "ring")

    Column(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val width = 22.dp.toPx()
                val corner = Offset(width / 2, width / 2)
                val area = Size(size.width - width, size.height - width)
                drawArc(Panel2, 0f, 360f, false, corner, area, style = Stroke(width))
                var start = -90f
                slices.forEach { slice ->
                    val angle = 360f * (slice.bytes.toFloat() / stats.total.coerceAtLeast(1)) * sweep
                    drawArc(slice.color, start, angle, false, corner, area, style = Stroke(width))
                    start += angle
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(formatSize(stats.free), color = Bright, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("free of ${formatSize(stats.total)}", color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        slices.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { slice ->
                    GradientTile(slice.color, Modifier.weight(1f)) {
                        Text(slice.label, color = Bright, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text(formatSize(slice.bytes), color = Bright, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.height(10.dp))
                        SegmentBar(slice.bytes.toFloat() / used.coerceAtLeast(1), slice.color, segments = 12)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "${stats.files} files in ${stats.folders} folders" +
                if (stats.partial) " · very large drive, not everything counted" else "",
            color = Muted,
            fontSize = 12.sp
        )
    }
}
