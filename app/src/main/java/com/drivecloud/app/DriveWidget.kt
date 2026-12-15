package com.drivecloud.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.ui.components.formatSize
import kotlin.concurrent.thread

/**
 * On the home screen: whether the PC is on, how full the drive is, what fills it, and when backup
 * last ran. It is drawn in the app's own theme and accent color, so it matches the app.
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
                        store.edit()
                            .putLong("total", it.total).putLong("free", it.free)
                            .putLong("photos", it.photos).putLong("videos", it.videos)
                            .putLong("other", it.audio + it.documents + it.other)
                            .apply()
                    }
                }
                store.edit().putBoolean("online", online).apply()
            }
            val total = store.getLong("total", 0)
            val free = store.getLong("free", 0)
            val last = Camera.lastBackup(context)
            val used = if (total > 0) ((total - free).toFloat() / total).coerceIn(0f, 1f) else null
            val share = { key: String -> if (total > 0) store.getLong(key, 0).toFloat() / total else 0f }

            val look = WidgetArt.look(context)
            val density = context.resources.displayMetrics.density
            val ring = WidgetArt.ring((64 * density).toInt(), used, look)
            val tap = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val segments = listOf(
                share("photos") to look.accent,
                share("videos") to look.bright,
                share("other") to look.dim
            )

            for (id in ids) {
                val options = manager.getAppWidgetOptions(id)
                // Portrait uses the narrow width and tall height; landscape the other way round
                val portrait = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
                val widthDp = options.getInt(
                    if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 150
                ).coerceAtLeast(110)
                val heightDp = options.getInt(
                    if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 170
                ).coerceAtLeast(110)
                val card = WidgetArt.card((widthDp * density).toInt(), (heightDp * density).toInt(), density, look)
                // The bar spans the card inside its padding
                val barDp = (widthDp - 24).coerceAtLeast(60)
                val bar = WidgetArt.bar((barDp * density).toInt(), (8 * density).toInt(), segments, look)

                val views = RemoteViews(context.packageName, R.layout.widget_drive)
                views.setImageViewBitmap(R.id.widget_card, card)
                views.setImageViewBitmap(R.id.widget_ring, ring)
                views.setImageViewBitmap(R.id.widget_bar, bar)
                views.setImageViewResource(R.id.widget_logo, R.drawable.logo_icon)

                views.setTextViewText(R.id.widget_title, server?.name ?: "Drive Cloud")
                views.setTextColor(R.id.widget_title, look.text)

                // The number is big and its unit small, like a gauge: "373.2" then "GB free"
                val left = if (total > 0) formatSize(free) else "—"
                val number = left.substringBefore(' ')
                val unit = left.substringAfter(' ', "")
                val free24 = SpannableStringBuilder(number)
                if (unit.isNotEmpty() && total > 0) {
                    val from = free24.length
                    free24.append(" $unit free")
                    free24.setSpan(AbsoluteSizeSpan(11, true), from, free24.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    free24.setSpan(ForegroundColorSpan(look.muted), from, free24.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                views.setTextViewText(R.id.widget_free, free24)
                views.setTextColor(R.id.widget_free, look.text)

                views.setTextViewText(R.id.widget_space, if (total > 0) "of ${formatSize(total)}" else "Open the app once")
                views.setTextColor(R.id.widget_space, look.muted)

                views.setTextViewText(
                    R.id.widget_status,
                    // A narrow card has room for the dot only
                    when {
                        server == null -> if (widthDp < 150) "○" else "Not connected"
                        online -> if (widthDp < 150) "●" else "● Online"
                        else -> if (widthDp < 150) "●" else "● Offline"
                    }
                )
                views.setTextColor(R.id.widget_status, if (online) look.accent else look.muted)

                // A key to the bar: each name is led by a dot in its own color
                val legend = SpannableStringBuilder()
                listOf("Photos" to look.accent, "Videos" to look.bright, "Other" to look.dim).forEachIndexed { i, (name, color) ->
                    if (i > 0) legend.append("   ")
                    val at = legend.length
                    legend.append("●")
                    legend.setSpan(ForegroundColorSpan(color), at, legend.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    legend.append(" $name")
                }
                views.setTextViewText(R.id.widget_legend, if (total > 0) legend else "")
                views.setTextColor(R.id.widget_legend, look.muted)

                views.setTextViewText(
                    R.id.widget_backup,
                    if (last == 0L) "No backup yet" else "Backed up " + DateUtils.getRelativeTimeSpanString(last)
                )
                // A small widget keeps the essentials: the key and the backup line need more height
                views.setViewVisibility(R.id.widget_legend, if (heightDp >= 205) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.widget_backup, if (heightDp >= 185) View.VISIBLE else View.GONE)
                views.setTextColor(R.id.widget_backup, look.muted)
                views.setOnClickPendingIntent(R.id.widget_root, tap)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
