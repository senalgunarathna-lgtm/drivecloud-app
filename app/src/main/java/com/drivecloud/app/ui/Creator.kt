package com.drivecloud.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Extra tools for people who make photos and video, off unless asked for. */
object Creator {
    var on by mutableStateOf(false)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("drivecloud_creator", Context.MODE_PRIVATE)

    fun load(context: Context) {
        on = prefs(context).getBoolean("on", false)
    }

    fun set(context: Context, value: Boolean) {
        on = value
        prefs(context).edit().putBoolean("on", value).apply()
    }
}
