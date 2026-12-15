package com.drivecloud.app.transfer

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns as Column
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.ui.AppPrefs

/** A photo or video on the phone, and the album it is in. */
data class PhoneMedia(val id: Long, val album: String, val source: Source)

/** Automatic backup: finds new photos and videos and queues them for upload. */
object Camera {

    /** How many new photos and videos are queued at a time, and how many may wait before more are added. */
    private const val BATCH = 200
    private const val MAX_WAITING = 300

    /** What to ask for when backup is switched on. */
    val permissions: Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        add(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }.toTypedArray()

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** True if the app may see the whole gallery, or the photos the user picked. */
    fun allowed(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= 34 && granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> true
        Build.VERSION.SDK_INT >= 33 -> granted(context, Manifest.permission.READ_MEDIA_IMAGES)
        else -> granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** True if Android only lets us see the photos the user picked, so backup can't get everything. */
    fun partial(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 34 &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) &&
            !granted(context, Manifest.permission.READ_MEDIA_IMAGES)

    /**
     * Photos and videos added since [since] (in seconds). Without gallery access Android shows
     * only the files this app made itself.
     */
    fun find(context: Context, since: Long, cameraOnly: Boolean): List<PhoneMedia> {
        val columns = arrayOf(
            Column._ID, Column.DISPLAY_NAME, Column.SIZE, Column.DATE_MODIFIED, Column.MEDIA_TYPE, Column.BUCKET_DISPLAY_NAME
        )
        var where = "${Column.MEDIA_TYPE} IN (?, ?) AND ${Column.DATE_ADDED} >= ?"
        val args = mutableListOf(
            Column.MEDIA_TYPE_IMAGE.toString(), Column.MEDIA_TYPE_VIDEO.toString(), since.toString()
        )
        // Files downloaded from the drive must not be sent straight back to it
        listOf("Download/DriveCloud", "Pictures/DriveCloud", "Movies/DriveCloud").forEach {
            where += " AND ${Column.RELATIVE_PATH} NOT LIKE ?"
            args.add("$it/%")
        }
        if (cameraOnly) {
            where += " AND ${Column.RELATIVE_PATH} LIKE ?"
            args.add("DCIM/%")
        }

        val found = mutableListOf<PhoneMedia>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, where, args.toTypedArray(),
            "${Column._ID} ASC"
        )?.use { row ->
            while (row.moveToNext()) {
                val id = row.getLong(0)
                val size = row.getLong(2)
                if (size <= 0) continue
                val base = if (row.getInt(4) == Column.MEDIA_TYPE_VIDEO) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                // The album becomes a folder on the drive
                val album = row.getString(5).orEmpty()
                    .replace(Regex("""[<>:"/\\|?*]"""), "_").trim().trimEnd('.').ifEmpty { "Other" }
                found.add(
                    PhoneMedia(
                        id, album,
                        Source(ContentUris.withAppendedId(base, id), row.getString(1), size, row.getLong(3).toDouble())
                    )
                )
            }
        }
        return found
    }

    /** Queues anything not queued before. Returns how many were added. */
    @Synchronized
    fun scan(context: Context): Int {
        val prefs = AppPrefs(context)
        if (!prefs.backupOn || !allowed(context)) return 0

        // Wait until the queue has drained: thousands of queued files make the app slow
        val waiting = Transfers.all().count { it.source == "backup" && !it.done && !it.failed }
        if (waiting > MAX_WAITING) return 0

        val seen = seen(context)
        // A few hundred at a time; the rest are picked up by later scans
        val found = find(context, prefs.backupSince, prefs.backupCameraOnly)
            .filter { it.id.toString() !in seen }
            .take(BATCH)
        if (found.isEmpty()) return 0

        // Files the drive already has (after a reinstall, say) are marked done, not queued again
        val present = alreadyOnDrive(context, prefs, found)
        val queue = found.filterIndexed { index, _ -> index !in present }
        if (queue.isNotEmpty()) {
            Transfers.backup(
                context,
                queue.map { it.source to "${prefs.backupFolder}/${it.album}" },
                prefs.backupServerId,
                prefs.backupDrive
            )
        }
        store(context).edit().putStringSet("seen", seen + found.map { it.id.toString() }).apply()
        return queue.size
    }

    /** Positions in [found] that the drive already has, or none if the PC can't be asked right now. */
    private fun alreadyOnDrive(context: Context, prefs: AppPrefs, found: List<PhoneMedia>): Set<Int> {
        Servers.init(context)
        val server = Servers.all.firstOrNull { it.id == prefs.backupServerId } ?: return emptySet()
        val drive = server.copy(drive = prefs.backupDrive)
        return runCatching {
            CloudApi { drive }.have(
                found.map { Triple("${prefs.backupFolder}/${it.album}/${it.source.name}", it.source.size, it.source.modified) }
            )
        }.getOrDefault(emptySet())
    }

    private fun store(context: Context) = context.getSharedPreferences("drivecloud_backup", Context.MODE_PRIVATE)

    private fun seen(context: Context): Set<String> = store(context).getStringSet("seen", emptySet()).orEmpty()

    /** How many photos and videos backup has picked up so far. */
    fun foundCount(context: Context): Int = seen(context).size

    /** When a file was last backed up, or 0. */
    fun lastBackup(context: Context): Long = store(context).getLong("last", 0)

    fun markDone(context: Context) {
        store(context).edit().putLong("last", System.currentTimeMillis()).apply()
    }

    /** Lets these be picked up again, for example after the backup folder changed. */
    @Synchronized
    fun forget(context: Context, ids: Collection<String>) {
        store(context).edit().putStringSet("seen", seen(context) - ids.toSet()).apply()
    }

    /** Forgets what was already queued. The PC still skips files it has. */
    fun reset(context: Context) {
        store(context).edit().clear().apply()
    }
}
