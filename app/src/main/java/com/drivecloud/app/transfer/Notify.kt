package com.drivecloud.app.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.drivecloud.app.MainActivity
import com.drivecloud.app.R
import com.drivecloud.app.ui.components.formatSize
import java.text.NumberFormat

object Notify {
    private const val PROGRESS = 1
    private const val FINISHED = 2
    private const val CONNECTED = 3
    private const val BLUE = 0xFF8FD3EA.toInt()
    const val LINK = 4

    private fun manager(context: Context): NotificationManager =
        context.getSystemService(NotificationManager::class.java).also {
            it.createNotificationChannel(
                NotificationChannel("transfers", "Uploads and downloads", NotificationManager.IMPORTANCE_LOW)
            )
            it.createNotificationChannel(
                NotificationChannel("pc-online", "PC online", NotificationManager.IMPORTANCE_HIGH)
                    .apply { enableVibration(true) }
            )
            it.createNotificationChannel(
                NotificationChannel("link", "Waiting for your PC", NotificationManager.IMPORTANCE_MIN)
            )
        }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    /**
     * The progress notice. It asks to be a "Live Update", which is what Samsung shows in the
     * Now Bar, on the lock screen and as a small chip in the status bar.
     */
    private fun progress(context: Context): Notification {
        val all = Transfers.all()
        val running = all.filter { it.state == TransferState.RUNNING }
        val left = all.count { it.active }
        val done = Transfers.finishedInBatch
        // By files, plus how far the ones being copied have got
        val fraction =
            if (left == 0) 0f else (done + running.sumOf { it.progress.toDouble() }.toFloat()) / (done + left)
        val permille = (fraction * 1000).toInt().coerceIn(0, 1000)

        val title = when (left) {
            0 -> "Drive Cloud"
            1 -> "1 file left"
            else -> "${NumberFormat.getIntegerInstance().format(left)} files left"
        }
        val pace = Transfers.overall()
        val text = pace ?: if (running.isEmpty()) "Waiting to start" else "Measuring speed…"
        val current = running.firstOrNull()?.name
        // A few characters for the status bar chip and the closed Now Bar
        val short =
            if (Transfers.speed > 0f && running.isNotEmpty()) "${formatSize(Transfers.speed.toLong())}/s"
            else "$left left"
        val pause = PendingIntent.getBroadcast(
            context, 1, Intent(context, PauseReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
        )

        if (Build.VERSION.SDK_INT >= 36) {
            val bar = Notification.ProgressStyle()
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(1000).setColor(BLUE)))
                .setProgress(permille)
                .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_stat_cloud))
            return Notification.Builder(context, "transfers")
                .setSmallIcon(R.drawable.ic_stat_cloud)
                .setContentTitle(title)
                .setContentText(text)
                .setSubText(current)
                .setStyle(bar)
                .setShortCriticalText(short)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(context))
                .addAction(Notification.Action.Builder(null, "Pause all", pause).build())
                .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
                .build()
        }

        return NotificationCompat.Builder(context, "transfers")
            .setSmallIcon(R.drawable.ic_stat_cloud)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(current)
            .setProgress(1000, permille, running.isEmpty())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .addAction(0, "Pause all", pause)
            .build()
    }

    /** The quiet ongoing notice Android requires while the app listens for the PC. */
    fun watching(context: Context): Notification {
        manager(context)
        return NotificationCompat.Builder(context, "link")
            .setSmallIcon(R.drawable.ic_stat_cloud)
            .setContentTitle("Waiting for your PC")
            .setContentText("You'll hear as soon as it starts sharing")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openApp(context))
            .build()
    }

    fun foreground(context: Context): ForegroundInfo {
        manager(context)
        return ForegroundInfo(PROGRESS, progress(context), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    fun update(context: Context) {
        manager(context).notify(PROGRESS, progress(context))
    }

    fun clear(context: Context) {
        manager(context).cancel(PROGRESS)
    }

    fun finished(context: Context, count: Int) {
        manager(context).apply {
            notify(
                FINISHED,
                NotificationCompat.Builder(context, "transfers")
                    .setSmallIcon(R.drawable.ic_stat_cloud)
                    .setContentTitle(if (count == 1) "1 transfer finished" else "$count transfers finished")
                    .setAutoCancel(true)
                    .setContentIntent(openApp(context))
                    .build()
            )
        }
    }

    private fun alert(context: Context, title: String, text: String, open: PendingIntent) =
        NotificationCompat.Builder(context, "pc-online")
            .setSmallIcon(R.drawable.ic_stat_cloud)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(open)

    fun backingUp(context: Context, name: String, count: Int) {
        val what = if (count == 1) "1 photo or video" else "$count photos and videos"
        manager(context).notify(
            CONNECTED,
            alert(context, "$name is online", "Backing up $what", openApp(context)).build()
        )
    }

    fun offerBackup(context: Context, name: String) {
        val start = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).putExtra("offerBackup", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager(context).notify(
            CONNECTED,
            alert(context, "$name is online", "Back up your photos and videos?", start)
                .addAction(0, "Back up now", start)
                .build()
        )
    }

    fun connected(context: Context, name: String) {
        manager(context).notify(
            CONNECTED,
            NotificationCompat.Builder(context, "pc-online")
                .setSmallIcon(R.drawable.ic_stat_cloud)
                .setContentTitle("Drive connected")
                .setContentText("$name is online")
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build()
        )
    }
}

/** The "Pause all" button on the notification. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Transfers.init(context)
        Transfers.pauseAll(context)
    }
}
