package com.drivecloud.app.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import com.drivecloud.app.ui.components.DcFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.drivecloud.app.ui.components.DcOutlinedButton as OutlinedButton
import com.drivecloud.app.ui.components.DcSwitch as Switch
import androidx.compose.material3.Text
import com.drivecloud.app.ui.components.DcTextButton as TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.transfer.Transfer
import com.drivecloud.app.transfer.TransferState
import com.drivecloud.app.transfer.Transfers
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Look

/** Returns a function that switches camera backup on, asking for permission first if needed. */
@Composable
fun rememberBackupStarter(vm: CloudViewModel): (everything: Boolean) -> Unit {
    val context = LocalContext.current
    var everything by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Camera.allowed(context)) vm.startBackup(everything)
        else vm.showToast("Backup needs access to your photos")
    }
    return { includeOld ->
        everything = includeOld
        when {
            !vm.server.canWrite -> vm.showToast("You have read-only access to this drive")
            Camera.allowed(context) -> vm.startBackup(includeOld)
            else -> {
                // Asked together, because Android shows only one permission request at a time
                val notify =
                    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
                ask.launch(Camera.permissions + notify)
            }
        }
    }
}

/** The Transfers tab: what is coming down, what is going up, and how the camera backup is doing. */
@Composable
fun TransfersScreen(vm: CloudViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text("Transfers", style = MaterialTheme.typography.headlineMedium, color = Bright)
        Spacer(Modifier.height(12.dp))
        PillTabs(
            labels = listOf("Active", "Downloads", "Uploads", "Backup"),
            selected = vm.transferSection,
            onSelect = { vm.transferSection = it }
        )
        Spacer(Modifier.height(6.dp))
        AnimatedContent(
            targetState = vm.transferSection,
            transitionSpec = {
                val forward = targetState > initialState
                (slideInHorizontally(tween(260)) { if (forward) it / 5 else -it / 5 } + fadeIn(tween(260))) togetherWith
                    (slideOutHorizontally(tween(200)) { if (forward) -it / 5 else it / 5 } + fadeOut(tween(140)))
            },
            label = "section"
        ) { section ->
            when (section) {
                0 -> Active(vm)
                1 -> Downloads(vm)
                2 -> Uploads(vm)
                else -> Backup(vm)
            }
        }
    }
}

@Composable
private fun TransferList(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().fadingEdges(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 200.dp),
        content = content
    )
}

/** Everything not yet finished, whoever started it: what is moving now, then what is waiting. */
@Composable
private fun Active(vm: CloudViewModel) {
    val unfinished = vm.transfers.filter { !it.done }
    val running = unfinished.filter { it.state == TransferState.RUNNING }
    // Newest were added at the front and are sent first
    val waiting = unfinished.filter { it.state == TransferState.QUEUED || it.state == TransferState.WAITING }
    val stopped = unfinished.filter { it.paused || it.failed }
    TransferList {
        if (unfinished.isEmpty()) {
            item { Empty(Icons.Default.CheckCircle, "Nothing transferring", "Uploads, downloads and backup show here.") }
        } else {
            item(key = "summary") { Summary(unfinished.size, running) }
        }
        items(running, key = { it.id }) { TransferRow(vm, it, Modifier.animateItem()) }
        items(stopped.take(20), key = { it.id }) { TransferRow(vm, it, Modifier.animateItem()) }
        if (waiting.isNotEmpty()) {
            item(key = "next") {
                Text("Up next · ${waiting.size}", color = Bright, fontWeight = FontWeight.SemiBold)
            }
        }
        items(waiting.take(50), key = { it.id }) { TransferRow(vm, it, Modifier.animateItem()) }
        if (waiting.size > 50) {
            item(key = "more") { Text("and ${waiting.size - 50} more", color = Muted, fontSize = 13.sp) }
        }
    }
}

/** How many are left, how fast it is going and when it should be done. */
@Composable
private fun Summary(left: Int, running: List<Transfer>) {
    val pace = Transfers.overall()
    val done = if (running.isEmpty()) 0f else running.map { it.progress }.average().toFloat()
    GradientTile(Accent, Modifier.fillMaxWidth()) {
        Text(
            if (left == 1) "1 file left" else "$left files left",
            color = Bright,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            pace ?: if (running.isEmpty()) "Waiting to start" else "Measuring speed…",
            color = Bright,
            fontSize = 14.sp
        )
        Spacer(Modifier.height(10.dp))
        WavyProgressBar(progress = { done }, waving = running.isNotEmpty())
    }
}

@Composable
private fun Downloads(vm: CloudViewModel) {
    val items = vm.transfers.filter { !it.isUpload }
    val finished = items.filter { it.done }
    TransferList {
        if (items.isEmpty()) {
            item { Empty(Icons.Default.Download, "No downloads yet", "Files you save to this phone show up here.") }
        }
        items(items.filter { !it.done }, key = { it.id }) { TransferRow(vm, it, Modifier.animateItem()) }
        if (finished.isNotEmpty()) {
            item(key = "finished") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Finished", color = Bright, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { finished.forEach { vm.cancel(it) } }) { Text("Clear list", color = Accent) }
                }
            }
        }
        items(finished, key = { it.id }) { TransferRow(vm, it, Modifier.animateItem()) }
    }
}

@Composable
private fun Uploads(vm: CloudViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) {
        if (it.isNotEmpty()) vm.upload(it)
    }
    // Files you chose, plus whatever backup is sending right now
    val items = vm.transfers.filter {
        it.isUpload && (it.source != "backup" || it.state == TransferState.RUNNING || it.failed)
    }
    TransferList {
        if (vm.server.canWrite) {
            item(key = "drop") {
                GradientTile(
                    Accent,
                    Modifier.fillMaxWidth(),
                    onClick = {
                        picker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    }
                ) {
                    TileTitle(Icons.Default.CloudUpload, "Choose photos and videos")
                    Spacer(Modifier.height(4.dp))
                    Text("They go to “${vm.prefs.uploadFolder}” on ${vm.server.name}", color = Muted, fontSize = 12.sp)
                }
            }
        }
        if (items.isEmpty()) {
            item { Empty(Icons.Default.CloudUpload, "No uploads yet", "Pick files here, or share them from any app.") }
        }
        items(items, key = { it.id }) { TransferRow(vm, it, Modifier.animateItem()) }
    }
}

@Composable
private fun Backup(vm: CloudViewModel) {
    val context = LocalContext.current
    val start = rememberBackupStarter(vm)
    val prefs = vm.prefs
    val unfinished = vm.transfers.filter { it.source == "backup" && !it.done }
    val failed = unfinished.count { it.failed }
    val waiting = unfinished.size - failed
    val running = unfinished.filter { it.state == TransferState.RUNNING }
    // Read again whenever the number of unfinished backups changes
    val total = remember(unfinished.size, prefs.backupOn) { Camera.foundCount(context) }
    val saved = (total - unfinished.size).coerceAtLeast(0)
    val last = remember(unfinished.size) { Camera.lastBackup(context) }
    val inFlight = running.sumOf { it.progress.toDouble() }
    val progress = if (total == 0) 0f else ((saved + inFlight) / total).toFloat()

    TransferList {
        item(key = "status") {
            Column(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DottedRing(
                    progress = if (prefs.backupOn && total == 0) 1f else progress,
                    diameter = 200.dp,
                    color = if (failed > 0) Color(0xFFFF8A80) else Accent,
                    busy = running.isNotEmpty()
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        when {
                            !prefs.backupOn -> {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, tint = Muted)
                                Text("Off", color = Bright, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                            }
                            unfinished.isEmpty() -> {
                                Icon(Icons.Default.CloudDone, contentDescription = null, tint = Accent)
                                Text("Up to date", color = Bright, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                            else -> {
                                Text(
                                    "${(progress * 100).toInt()}%",
                                    color = Bright,
                                    fontSize = 38.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    if (running.isNotEmpty()) "backing up" else "waiting",
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    when {
                        !prefs.backupOn -> "New photos and videos aren't being copied yet"
                        running.isNotEmpty() ->
                            "$waiting left" + (Transfers.overall()?.let { " · $it" } ?: "")
                        unfinished.isNotEmpty() -> unfinished.last().status
                        last > 0 -> "Last backup " + DateUtils.getRelativeTimeSpanString(last)
                        else -> "Watching your camera for new photos"
                    },
                    color = Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (prefs.backupOn) {
            item(key = "counts") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CountTile(Icons.Default.CheckCircle, "Backed up", saved, total, Color(0xFF3DDC97), Modifier.weight(1f))
                    CountTile(Icons.Default.Schedule, "Waiting", waiting, total, Color(0xFF7FA6FF), Modifier.weight(1f))
                    CountTile(Icons.Default.ErrorOutline, "Failed", failed, total, Color(0xFFFF8A80), Modifier.weight(1f))
                }
            }
        }

        item(key = "controls") {
            Column(
                Modifier.fillMaxWidth().glass().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BackupControls(vm)
                if (failed > 0) {
                    TextButton(onClick = { unfinished.filter { it.failed }.forEach { vm.resume(it) } }) {
                        Text("Retry $failed failed", color = Accent)
                    }
                }
            }
        }

        items(unfinished.filter { it.failed }.take(10) + running, key = { it.id }) {
            TransferRow(vm, it, Modifier.animateItem())
        }
    }
}

/** The switch and choices for automatic backup, shown here and in Settings. */
@Composable
fun BackupControls(vm: CloudViewModel) {
    val context = LocalContext.current
    val start = rememberBackupStarter(vm)
    val prefs = vm.prefs
    var choosing by remember { mutableStateOf(false) }

    val feel = rememberFeel()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Automatic backup", color = Bright)
            Text("Copies your photos and videos to the drive", color = Muted, fontSize = 12.sp)
        }
        Switch(
            checked = prefs.backupOn,
            onCheckedChange = {
                feel(if (it) Feel.SWITCH_ON else Feel.SWITCH_OFF)
                if (it) start(true) else vm.stopBackup()
            }
        )
    }

    // Where they go
    val target = Servers.find(prefs.backupServerId) ?: vm.server
    val driveId = if (Servers.find(prefs.backupServerId) != null) prefs.backupDrive else vm.server.drive
    val drive = target.drives.firstOrNull { it.id == driveId }?.label ?: driveId.ifEmpty { "drive" }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Look.colors.tile)
            .clickable {
                if (vm.server.canWrite) choosing = true else vm.showToast("You have read-only access to this drive")
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Folder, contentDescription = null, tint = Accent)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Back up to", color = Muted, fontSize = 11.sp)
            Text(
                "${target.name} · $drive · ${prefs.backupFolder.ifEmpty { "top of the drive" }}",
                color = Bright,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text("Change", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !prefs.backupCameraOnly,
            onClick = { vm.setBackupCameraOnly(false) },
            label = { Text("All photos and videos") }
        )
        FilterChip(
            selected = prefs.backupCameraOnly,
            onClick = { vm.setBackupCameraOnly(true) },
            label = { Text("Camera only") }
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Only on Wi‑Fi", color = Bright, modifier = Modifier.weight(1f))
        Switch(
            checked = prefs.backupWifiOnly,
            onCheckedChange = {
                feel(if (it) Feel.SWITCH_ON else Feel.SWITCH_OFF)
                prefs.setBackupWifiOnly(it)
            }
        )
    }
    if (prefs.backupOn && Camera.partial(context)) {
        Text(
            "Android only shows this app the photos you picked. To back up everything, allow access to " +
                "all photos in the phone's settings for Drive Cloud.",
            color = Color(0xFFFF8A80),
            fontSize = 12.sp
        )
    }
    if (prefs.backupOn) {
        OutlinedButton(onClick = { start(true) }) { Text("Check everything again") }
    }

    if (choosing) {
        BackupLocationDialog(
            vm,
            onPick = { d, folder -> vm.setBackupLocation(d, folder) },
            onDismiss = { choosing = false }
        )
    }
}

/** Asks once whether to back up automatically, and again if a notification asks for it. */
@Composable
fun BackupOffer(vm: CloudViewModel) {
    val start = rememberBackupStarter(vm)
    val server = vm.server
    val due = !vm.prefs.backupOn && server.canWrite && server.token.isNotEmpty() &&
        (vm.offerBackup || (vm.online && !vm.prefs.backupAsked))
    if (!due) return
    fun close() {
        vm.offerBackup = false
        vm.prefs.setBackupAsked()
    }
    ConfirmDialog(
        title = "Back up automatically?",
        text = "Your photos and videos will be copied to “${vm.prefs.backupFolder}” on ${server.name}, " +
            "and new ones will follow. You can change the folder or turn this off in Settings.",
        confirm = "Turn on",
        onConfirm = { start(true) },
        onDismiss = { close() }
    )
}

@Composable
private fun CountTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: Int,
    total: Int,
    color: Color,
    modifier: Modifier
) {
    GradientTile(color, modifier) {
        Icon(icon, contentDescription = null, tint = Bright)
        Spacer(Modifier.height(10.dp))
        Text("$value", color = Bright, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = Muted, fontSize = 11.sp, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        SegmentBar(if (total == 0) 0f else value.toFloat() / total, color, segments = 8)
    }
}

@Composable
private fun Empty(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, tint = Muted, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = Bright, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Muted, fontSize = 13.sp)
    }
}

/** Opens a downloaded file in whichever app handles it. */
private fun openDownload(context: Context, vm: CloudViewModel, t: Transfer) {
    val uri = Uri.parse(t.localUri)
    val type = context.contentResolver.getType(uri) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        vm.showToast("No app can open this file")
    }
}

@Composable
private fun TransferRow(vm: CloudViewModel, transfer: Transfer, modifier: Modifier) {
    val context = LocalContext.current
    val feel = rememberFeel()
    val shake = remember { Animatable(0f) }
    LaunchedEffect(transfer.failed) {
        if (transfer.failed) {
            listOf(12f, -12f, 8f, -8f, 4f, 0f).forEach { shake.animateTo(it, tween(50)) }
        }
    }
    val openable = transfer.done && !transfer.isUpload && transfer.localUri.isNotEmpty()

    PressableCard(
        modifier = modifier.offset(x = shake.value.dp),
        onClick = { if (openable) openDownload(context, vm, transfer) }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TransferBadge(transfer, if (transfer.isUpload) Icons.Default.CloudUpload else Icons.Default.Download)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    transfer.name,
                    color = Bright,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(transferDetail(transfer), color = Muted, fontSize = 12.sp)
                transferSpeed(transfer)?.let { Text(it, color = Accent, fontSize = 12.sp) }
                if (!transfer.done && !transfer.failed) {
                    Spacer(Modifier.height(4.dp))
                    WavyProgressBar(
                        progress = { transfer.progress },
                        waving = transfer.state == TransferState.RUNNING
                    )
                }
            }
            when (transfer.state) {
                TransferState.DONE -> if (openable) {
                    IconButton(onClick = { openDownload(context, vm, transfer) }) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open", tint = Bright)
                    }
                }
                TransferState.FAILED -> IconButton(onClick = { feel(Feel.CLICK); vm.resume(transfer) }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Retry", tint = Bright)
                }
                TransferState.PAUSED -> IconButton(onClick = { feel(Feel.CLICK); vm.resume(transfer) }) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Resume", tint = Bright)
                }
                else -> IconButton(onClick = { feel(Feel.CLICK); vm.pause(transfer) }) {
                    Icon(Icons.Default.Pause, contentDescription = "Pause", tint = Bright)
                }
            }
            if (!transfer.done) {
                IconButton(onClick = { feel(Feel.HEAVY); vm.cancel(transfer) }) {
                    Icon(Icons.Default.Close, contentDescription = "Cancel", tint = Muted)
                }
            }
        }
    }
}
