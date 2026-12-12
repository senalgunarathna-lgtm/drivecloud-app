package com.drivecloud.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.transfer.Transfer
import com.drivecloud.app.transfer.TransferState
import com.drivecloud.app.transfer.Transfers
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.drivecloud.app.ui.theme.Panel2

/** How fast one transfer is going and how long it has left. */
fun transferSpeed(t: Transfer): String? {
    if (t.state != TransferState.RUNNING || t.speed <= 0f || t.total <= 0) return null
    val left = (1f - t.progress) * t.total
    return "${formatSize(t.speed.toLong())}/s · ${timeLeft(left / t.speed)}"
}

/** "42% · 1.8 GB of 4.4 GB" while bytes are moving or paused, otherwise the status text. */
fun transferDetail(t: Transfer): String {
    val amount = if (t.total > 0) {
        "${(t.progress * 100).toInt()}% · ${formatSize((t.progress.toDouble() * t.total).toLong())} of ${formatSize(t.total)}"
    } else {
        ""
    }
    return when {
        t.state == TransferState.RUNNING && amount.isNotEmpty() -> amount
        t.state == TransferState.PAUSED && amount.isNotEmpty() -> "Paused · $amount"
        else -> t.status
    }
}

/** Card above the dock that shows unfinished transfers. Tap to see each one. */
@Composable
fun TransferBar(vm: CloudViewModel, visible: Boolean, modifier: Modifier = Modifier) {
    val live = vm.transfers.filter { !it.done }
    val moving = live.filter { !it.failed }
    val failed = live.size - moving.size
    var expanded by remember { mutableStateOf(false) }
    val single = live.singleOrNull()
    val shape = RoundedCornerShape(24.dp)
    val haze = LocalHaze.current
    fun average() = if (moving.isEmpty()) 0f else moving.map { it.progress }.average().toFloat()

    AnimatedVisibility(
        visible = visible && live.isNotEmpty(),
        modifier = modifier,
        enter = slideInVertically(tween(280)) { it } + fadeIn(tween(280)),
        exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(220))
    ) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth()
                .frosted(shape, haze)
                .clickable(
                    enabled = single == null,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { expanded = !expanded }
                .animateContentSize()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (live.firstOrNull()?.isUpload == true) Icons.Default.Upload else Icons.Default.Download,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Title(
                        single?.name ?: if (moving.isNotEmpty()) {
                            "${moving.size} transfers" + if (failed > 0) " · $failed failed" else ""
                        } else {
                            "$failed failed"
                        }
                    )
                    val detail = when {
                        single != null -> transferDetail(single)
                        moving.isNotEmpty() -> "${(average() * 100).toInt()}% · tap to see each"
                        else -> "Tap to retry or dismiss"
                    }
                    Text(detail, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val pace = if (single != null) transferSpeed(single) else Transfers.overall()
                    pace?.let { Text(it, color = Accent, fontSize = 12.sp, maxLines = 1) }
                }
                if (single != null) {
                    Actions(vm, single)
                } else {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = if (expanded) "Show less" else "Show all",
                        tint = Muted,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }

            if (moving.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                WavyProgressBar(
                    progress = { average() },
                    waving = moving.any { it.state == TransferState.RUNNING },
                    modifier = Modifier.padding(end = 8.dp)
                )
            }

            if (expanded && single == null) {
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    live.take(30).forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Title(t.name)
                                Text(transferDetail(t), color = Muted, fontSize = 12.sp)
                            }
                            Actions(vm, t)
                        }
                    }
                    if (live.size > 30) Text("and ${live.size - 30} more", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(
        text,
        color = Bright,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** Pause, resume or retry, and a button to cancel or dismiss. */
@Composable
private fun Actions(vm: CloudViewModel, t: Transfer) {
    val feel = rememberFeel()
    Row {
        when (t.state) {
            TransferState.FAILED -> IconButton(onClick = { feel(Feel.CLICK); vm.resume(t) }) {
                Icon(Icons.Default.Refresh, contentDescription = "Retry", tint = Bright)
            }
            TransferState.PAUSED -> IconButton(onClick = { feel(Feel.CLICK); vm.resume(t) }) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Resume", tint = Bright)
            }
            else -> IconButton(onClick = { feel(Feel.CLICK); vm.pause(t) }) {
                Icon(Icons.Default.Pause, contentDescription = "Pause", tint = Bright)
            }
        }
        IconButton(
            onClick = { feel(Feel.HEAVY); vm.cancel(t) },
            modifier = Modifier.padding(start = 2.dp).clip(CircleShape).background(Panel2)
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = if (t.failed) "Dismiss" else "Cancel",
                tint = Bright
            )
        }
    }
}
