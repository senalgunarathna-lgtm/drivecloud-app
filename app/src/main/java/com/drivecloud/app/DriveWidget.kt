package com.drivecloud.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.RemoteViews
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.ui.components.formatSize
import kotlin.concurrent.thread

/**
 * On the home screen: whether the PC is on, how full the drive is and when backup last ran.
 * It is drawn in the app's own theme and accent color, so it matches whatever the app looks like.
 */
class DriveWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val done = goAsync()
        thread {
            runCatching { refresh(context) }
            done.finish()
        }
    }

    /** Resized: draw the card again at the new size, without asking the PC. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        val done = goAsync()
        thread {
            runCatching { refresh(context, fetch = false) }
            done.finish()
        }
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("drivecloud_widget", Context.MODE_PRIVATE)

        /** Asks the PC (unless [fetch] is false) and redraws. Blocks, so call it off the main thread. */
        fun refresh(context: Context, fetch: Boolean = true) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DriveWidget::class.java))
            if (ids.isEmpty()) return
            Servers.init(context)
            // a friend's drive under a watch pass is none of the home screen's business
            val server = Servers.current.takeIf { it.token.isNotEmpty() && !it.isPass }
            val store = prefs(context)
            var online = store.getBoolean("online", false)
            if (fetch) {
                online = false
                if (server != null) {
                    runCatching { CloudApi { server }.stats(false) }.onSuccess {
                        online = true
                        store.edit().putLong("total", it.total).putLong("free", it.free).apply()
                    }
                }
                store.edit().putBoolean("online", online).apply()
            }
            val total = store.getLong("total", 0)
            val free = store.getLong("free", 0)
            val last = Camera.lastBackup(context)
            val used = if (total > 0) ((total - free).toFloat() / total).coerceIn(0f, 1f) else null

            val look = WidgetArt.style(context)
            val density = context.resources.displayMetrics.density
            val ring = WidgetArt.ring((72 * density).toInt(), density, used, look)
            val tap = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )

            for (id in ids) {
                val options = manager.getAppWidgetOptions(id)
                // Portrait uses the narrow width and tall height; landscape the other way round
                val portrait = context.resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val widthDp = options.getInt(
                    if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 180
                ).coerceAtLeast(110)
                val heightDp = options.getInt(
                    if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 100
                ).coerceAtLeast(70)
                val card = WidgetArt.card((widthDp * density).toInt(), (heightDp * density).toInt(), density, look)

                val views = RemoteViews(context.packageName, R.layout.widget_drive)
                views.setImageViewBitmap(R.id.widget_card, card)
                views.setImageViewBitmap(R.id.widget_ring, ring)
                views.setImageViewResource(R.id.widget_logo, R.drawable.logo_icon)

                views.setTextViewText(R.id.widget_title, server?.name ?: "Drive Cloud")
                views.setTextColor(R.id.widget_title, look.text)
                // The big number is what is left on the drive
                views.setTextViewText(R.id.widget_free, if (total > 0) "${formatSize(free)} free" else "—")
                views.setTextColor(R.id.widget_free, look.text)
                views.setTextViewText(
                    R.id.widget_space,
                    if (total > 0) "of ${formatSize(total)}" else "Open the app once"
                )
                views.setTextColor(R.id.widget_space, look.muted)
                views.setTextViewText(
                    R.id.widget_status,
                    if (server == null) "Not connected" else if (online) "● Online" else "● Offline"
                )
                views.setTextColor(R.id.widget_status, if (online) look.accent else look.muted)
                views.setTextViewText(
                    R.id.widget_backup,
                    if (last == 0L) "No backup yet" else "Backed up " + DateUtils.getRelativeTimeSpanString(last)
                )
                views.setTextColor(R.id.widget_backup, look.muted)
                views.setOnClickPendingIntent(R.id.widget_root, tap)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
