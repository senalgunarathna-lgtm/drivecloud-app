package com.drivecloud.app.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf

enum class MotionLevel { FULL, REDUCED, OFF }

enum class DownloadDest(val label: String, val relativePath: String) {
    DOWNLOADS("Downloads", "Download/DriveCloud"),
    PICTURES("Pictures", "Pictures/DriveCloud"),
    MOVIES("Movies", "Movies/DriveCloud")
}

enum class SortMode { NAME, DATE, SIZE, TYPE }

enum class HapticLevel(val label: String) { OFF("Off"), LIGHT("Light"), FULL("Full") }

enum class ThumbQuality(val label: String, val sample: Int) {
    LOW("Low", 2),
    NORMAL("Normal", 1)
}

class AppPrefs(context: Context) {

    private val sp = context.getSharedPreferences("drivecloud", Context.MODE_PRIVATE)

    private val _motion = mutableStateOf(readEnum("motion", MotionLevel.FULL))
    val motion: MotionLevel get() = _motion.value

    // Older versions only had on or off
    private val _haptics = mutableStateOf(
        readEnum("hapticLevel", if (sp.getBoolean("haptics", true)) HapticLevel.FULL else HapticLevel.OFF)
    )
    val haptics: HapticLevel get() = _haptics.value

    private val _thumbQuality = mutableStateOf(readEnum("thumbQuality", ThumbQuality.NORMAL))
    val thumbQuality: ThumbQuality get() = _thumbQuality.value

    private val _downloadDest = mutableStateOf(readEnum("downloadDest", DownloadDest.DOWNLOADS))
    val downloadDest: DownloadDest get() = _downloadDest.value

    private val _uploadFolder = mutableStateOf(sp.getString("uploadFolder", "Phone Uploads") ?: "Phone Uploads")
    val uploadFolder: String get() = _uploadFolder.value

    private val _sortMode = mutableStateOf(readEnum("sortMode", SortMode.NAME))
    val sortMode: SortMode get() = _sortMode.value

    private val _sortDesc = mutableStateOf(sp.getBoolean("sortDesc", false))
    val sortDesc: Boolean get() = _sortDesc.value

    private val _connectAlerts = mutableStateOf(sp.getBoolean("connectAlerts", true))
    val connectAlerts: Boolean get() = _connectAlerts.value

    private val _appLock = mutableStateOf(sp.getBoolean("appLock", false))
    val appLock: Boolean get() = _appLock.value

    private val _onboarded = mutableStateOf(sp.getBoolean("onboarded", false))
    val onboarded: Boolean get() = _onboarded.value

    // ---- camera backup
    private val _backupOn = mutableStateOf(sp.getBoolean("backupOn", false))
    val backupOn: Boolean get() = _backupOn.value

    private val _backupWifiOnly = mutableStateOf(sp.getBoolean("backupWifiOnly", true))
    val backupWifiOnly: Boolean get() = _backupWifiOnly.value

    /** Only photos added after this time (in seconds) are backed up. */
    val backupSince: Long get() = sp.getLong("backupSince", 0)

    /** The PC and drive chosen when backup was switched on. */
    val backupServerId: String get() = sp.getString("backupServerId", "") ?: ""
    val backupDrive: String get() = sp.getString("backupDrive", "") ?: ""

    private inline fun <reified T : Enum<T>> readEnum(key: String, fallback: T): T =
        sp.getString(key, null)?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: fallback

    fun setMotion(v: MotionLevel) {
        _motion.value = v
        sp.edit().putString("motion", v.name).apply()
    }

    fun setHaptics(v: HapticLevel) {
        _haptics.value = v
        sp.edit().putString("hapticLevel", v.name).apply()
    }

    fun setThumbQuality(v: ThumbQuality) {
        _thumbQuality.value = v
        sp.edit().putString("thumbQuality", v.name).apply()
    }

    fun setDownloadDest(v: DownloadDest) {
        _downloadDest.value = v
        sp.edit().putString("downloadDest", v.name).apply()
    }

    fun setUploadFolder(v: String) {
        val cleaned = v.trim().replace("/", "-").ifEmpty { "Phone Uploads" }
        _uploadFolder.value = cleaned
        sp.edit().putString("uploadFolder", cleaned).apply()
    }

    fun setSortMode(v: SortMode) {
        _sortMode.value = v
        sp.edit().putString("sortMode", v.name).apply()
    }

    fun setSortDesc(v: Boolean) {
        _sortDesc.value = v
        sp.edit().putBoolean("sortDesc", v).apply()
    }

    fun setConnectAlerts(v: Boolean) {
        _connectAlerts.value = v
        sp.edit().putBoolean("connectAlerts", v).apply()
    }

    fun setAppLock(v: Boolean) {
        _appLock.value = v
        sp.edit().putBoolean("appLock", v).apply()
    }

    fun setOnboarded() {
        _onboarded.value = true
        sp.edit().putBoolean("onboarded", true).apply()
    }

    private val _backupFolder = mutableStateOf(sp.getString("backupFolder", "Phone Backup") ?: "Phone Backup")
    /** The folder on the drive that backups go into. */
    val backupFolder: String get() = _backupFolder.value

    private val _backupCameraOnly = mutableStateOf(sp.getBoolean("backupCameraOnly", false))
    val backupCameraOnly: Boolean get() = _backupCameraOnly.value

    private val _backupAsked = mutableStateOf(sp.getBoolean("backupAsked", false))
    /** True once the user has been offered automatic backup. */
    val backupAsked: Boolean get() = _backupAsked.value

    fun setBackupTarget(serverId: String, drive: String, folder: String) {
        _backupFolder.value = folder
        sp.edit()
            .putString("backupServerId", serverId)
            .putString("backupDrive", drive)
            .putString("backupFolder", folder)
            .apply()
    }

    fun setBackupCameraOnly(v: Boolean) {
        _backupCameraOnly.value = v
        sp.edit().putBoolean("backupCameraOnly", v).apply()
    }

    fun setBackupAsked() {
        _backupAsked.value = true
        sp.edit().putBoolean("backupAsked", true).apply()
    }

    fun startBackup(serverId: String, drive: String, since: Long) {
        _backupOn.value = true
        sp.edit()
            .putBoolean("backupOn", true)
            .putString("backupServerId", serverId)
            .putString("backupDrive", drive)
            .putLong("backupSince", since)
            .apply()
    }

    fun stopBackup() {
        _backupOn.value = false
        sp.edit().putBoolean("backupOn", false).apply()
    }

    fun setBackupWifiOnly(v: Boolean) {
        _backupWifiOnly.value = v
        sp.edit().putBoolean("backupWifiOnly", v).apply()
    }
}
