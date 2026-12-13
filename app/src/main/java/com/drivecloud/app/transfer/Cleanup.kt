package com.drivecloud.app.transfer

import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.provider.MediaStore
import com.drivecloud.app.data.ApiException
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.ui.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Removes photos and videos from the phone once they are safely on the drive.
 *
 * Nothing is offered for deletion unless the drive is reached right now and shows a file of the
 * same name and exactly the same size in the backup folder. Android itself then asks before
 * anything is removed, unless the user has allowed the app to manage media.
 */
object Cleanup {
    /** Android can only ask for this from version 11. */
    val supported get() = Build.VERSION.SDK_INT >= 30

    private fun prefs(context: Context) = context.getSharedPreferences("drivecloud_cleanup", Context.MODE_PRIVATE)

    /** When "delete after backup" was switched on, in seconds, or 0 when it is off. */
    fun since(context: Context): Long = prefs(context).getLong("since", 0)

    fun setAutomatic(context: Context, on: Boolean) {
        prefs(context).edit().putLong("since", if (on) System.currentTimeMillis() / 1000 else 0).apply()
    }

    /**
     * Backed-up items that were checked against the drive. [addedSince] limits it to files that
     * arrived on the phone after that time.
     */
    suspend fun safeToDelete(context: Context, addedSince: Long): List<PhoneMedia> = withContext(Dispatchers.IO) {
        val app = AppPrefs(context)
        val server = Servers.find(app.backupServerId)?.takeIf { it.canWrite } ?: return@withContext emptyList()
        if (!supported || !Camera.allowed(context)) return@withContext emptyList()
        val api = CloudApi { server.copy(drive = app.backupDrive) }
        if (!api.ping()) return@withContext emptyList()

        Camera.find(context, addedSince, app.backupCameraOnly)
            .groupBy { "${app.backupFolder}/${it.album}" }
            .flatMap { (folder, items) ->
                val there = try {
                    api.list(folder).associate { it.name to it.size }
                } catch (e: ApiException) {
                    emptyMap()
                } catch (e: java.io.IOException) {
                    emptyMap()
                }
                items.filter { there[it.source.name] == it.source.size }
            }
    }

    /** A file on the drive's backup folder that this phone no longer has. */
    data class Missing(val path: String, val size: Long)

    /** Names and sizes of every photo and video on the phone, wherever it is. */
    private fun onPhone(context: Context): Set<Pair<String, Long>> {
        val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
        val found = HashSet<Pair<String, Long>>()
        listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).forEach { uri ->
            context.contentResolver.query(uri, columns, null, null, null)?.use { row ->
                while (row.moveToNext()) found.add(row.getString(0).orEmpty() to row.getLong(1))
            }
        }
        return found
    }

    /** What was backed up and is not on the phone any more. Null when the drive can't be reached. */
    suspend fun missingFromPhone(context: Context): List<Missing>? = withContext(Dispatchers.IO) {
        val app = AppPrefs(context)
        val server = Servers.find(app.backupServerId)?.takeIf { it.canWrite } ?: return@withContext null
        val api = CloudApi { server.copy(drive = app.backupDrive) }
        if (!api.ping()) return@withContext null
        val here = onPhone(context)
        runCatching {
            api.list(app.backupFolder).filter { it.isDirectory }.flatMap { album ->
                api.list("${app.backupFolder}/${album.name}")
                    .filter { !it.isDirectory && (it.name to it.size) !in here }
                    .map { Missing("${app.backupFolder}/${album.name}/${it.name}", it.size) }
            }
        }.getOrNull()
    }

    /** What to launch so that Android removes these (after asking the user). */
    fun request(context: Context, items: List<PhoneMedia>): IntentSender? {
        if (!supported || items.isEmpty()) return null
        // Android limits how much can be asked for in one go
        return MediaStore.createDeleteRequest(context.contentResolver, items.take(500).map { it.source.uri })
            .intentSender
    }
}
