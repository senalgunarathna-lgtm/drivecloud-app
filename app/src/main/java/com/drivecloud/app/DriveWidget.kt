package com.drivecloud.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.widget.RemoteViews
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.ui.components.formatSize
import kotlin.concurrent.thread

/** On the home screen: whether the PC is on, how full the drive is and when backup last ran. */
class DriveWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val done = goAsync()
        thread {
            runCatching { refresh(context) }
            done.finish()
        }
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("drivecloud_widget", Context.MODE_PRIVATE)

        /** Asks the PC and redraws. Blocks, so call it off the main thread. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DriveWidget::class.java))
            if (ids.isEmpty()) return
            Servers.init(context)
            // a friend's drive under a watch pass is none of the home screen's business
            val server = Servers.current.takeIf { it.token.isNotEmpty() && !it.isPass }
            val store = prefs(context)
            var online = false
            if (server != null) {
                runCatching { CloudApi { server }.stats(false) }.onSuccess {
                    online = true
                    store.edit().putLong("total", it.total).putLong("free", it.free).apply()
                }
            }
            val total = store.getLong("total", 0)
            val free = store.getLong("free", 0)
            val last = Camera.lastBackup(context)

            val views = RemoteViews(context.packageName, R.layout.widget_drive)
            views.setTextViewText(
                R.id.widget_title,
                if (server == null) "Drive Cloud" else "${server.name} · ${if (online) "online" else "offline"}"
            )
            views.setTextViewText(
                R.id.widget_space,
                if (total > 0) "${formatSize(free)} free of ${formatSize(total)}" else "Open the app once"
            )
            views.setProgressBar(R.id.widget_bar, 100, if (total > 0) ((total - free) * 100 / total).toInt() else 0, false)
            views.setTextViewText(
                R.id.widget_backup,
                if (last == 0L) "No backup yet" else "Backed up " + DateUtils.getRelativeTimeSpanString(last)
            )
            views.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            manager.updateAppWidget(ids, views)
        }
    }
}
