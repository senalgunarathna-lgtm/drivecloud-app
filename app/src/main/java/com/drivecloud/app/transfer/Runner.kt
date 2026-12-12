package com.drivecloud.app.transfer

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.util.Log
import android.provider.MediaStore
import com.drivecloud.app.data.ApiException
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.ui.AppPrefs
import com.drivecloud.app.ui.DownloadDest
import com.drivecloud.app.ui.components.isImage
import com.drivecloud.app.ui.components.isVideoFile
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/** Carries out one transfer, resuming where an earlier attempt stopped. */
object Runner {

    /** Returns false when the PC can't be reached, so the queue should be tried again later. */
    fun run(context: Context, t: Transfer, stopped: () -> Boolean): Boolean {
        val server = Servers.find(t.serverId)
        if (server == null) {
            fail(context, t, "That PC was removed")
            return true
        }
        if (t.source == "backup" && AppPrefs(context).backupWifiOnly && metered(context)) {
            t.note = "Waiting for Wi‑Fi"
            t.state = TransferState.WAITING
            Transfers.save(context)
            return false
        }
        t.note = ""
        val api = CloudApi { server.copy(drive = t.drive) }
        val run = t.run
        val halt = { stopped() || t.state != TransferState.RUNNING || t.run != run }
        return try {
            if (t.isUpload) upload(context, api, t, halt) else download(context, api, t, halt)
            if (t.state == TransferState.RUNNING) {
                t.progress = 1f
                t.state = TransferState.DONE
                Transfers.release(context, t)
                Transfers.save(context)
                if (t.source != "backup") Transfers.countDone() else Camera.markDone(context)
            }
            true
        } catch (e: Exception) {
            recover(context, api, t, e, stopped)
        }
    }

    private fun recover(context: Context, api: CloudApi, t: Transfer, e: Exception, stopped: () -> Boolean): Boolean {
        Log.w("DriveCloud", "${if (t.isUpload) "Upload" else "Download"} of ${t.name} stopped: ${t.state}", e)
        // Paused or cancelled by the user
        if (t.state != TransferState.RUNNING) return true
        // The PC is still closing the copy that was just paused: give it a moment
        if (e is ApiException && e.code == 409 && ++t.attempts < 10) {
            Thread.sleep(2_000)
            if (t.state == TransferState.RUNNING) t.state = TransferState.QUEUED
            return true
        }
        if (stopped()) {
            t.state = TransferState.QUEUED
            Transfers.save(context)
            return true
        }
        // Drive unplugged, or the PC busy for a long time
        if (e is ApiException && (e.code == 503 || e.code == 409)) {
            t.note = if (e.code == 503) "Waiting for the drive…" else ""
            t.state = TransferState.WAITING
            Transfers.save(context)
            return false
        }
        if (e !is ApiException && e is IOException) {
            if (!api.ping()) {
                t.note = ""
                t.state = TransferState.WAITING
                Transfers.save(context)
                return false
            }
            if (++t.attempts < 3) {
                t.state = TransferState.QUEUED
                return true
            }
        }
        fail(context, t, e.message ?: "Something went wrong")
        return true
    }

    private fun fail(context: Context, t: Transfer, message: String) {
        t.note = message
        t.state = TransferState.FAILED
        Transfers.save(context)
    }

    private fun metered(context: Context) =
        context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    private fun progress(t: Transfer): (Long, Long) -> Unit = { done, total -> t.measure(done, total) }

    // ---- upload

    private fun upload(context: Context, api: CloudApi, t: Transfer, halt: () -> Boolean) {
        val resolver = context.contentResolver
        var uri = if (t.localUri.isEmpty()) null else Uri.parse(t.localUri)
        // Without this, Android strips the place a photo was taken from the copy it hands over
        if (uri != null && t.source == "backup" &&
            context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            uri = MediaStore.setRequireOriginal(uri)
        }

        val size = when {
            t.staged.isNotEmpty() -> File(t.staged).length()
            else -> resolver.openFileDescriptor(uri!!, "r")?.use { it.statSize } ?: -1L
        }.takeIf { it >= 0 } ?: throw ApiException(0, "Cannot read the file")
        t.total = size

        val status = api.uploadStatus(t.remotePath, t.id, size, t.modified)
        if (status.complete) {
            t.note = "Already on the drive"
            return
        }
        t.progress = if (size > 0) status.offset.toFloat() / size else 0f

        val input: InputStream =
            if (t.staged.isNotEmpty()) FileInputStream(t.staged)
            else resolver.openInputStream(uri!!) ?: throw ApiException(0, "Cannot read the file")
        input.use {
            skipFully(it, status.offset)
            t.startMeasuring(status.offset)
            api.upload(t.remotePath, t.id, it, status.offset, size, t.modified, halt, progress(t))
        }
    }

    private fun skipFully(input: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped <= 0) throw IOException("Cannot resume this file")
            left -= skipped
        }
    }

    // ---- download

    private fun download(context: Context, api: CloudApi, t: Transfer, halt: () -> Boolean) {
        val resolver = context.contentResolver
        var uri = if (t.localUri.isEmpty()) null else Uri.parse(t.localUri)
        var have = uri?.let { u ->
            runCatching { resolver.openFileDescriptor(u, "r")?.use { it.statSize } }.getOrNull()
        }
        if (uri == null || have == null) {
            uri = createFile(context, t)
            t.localUri = uri.toString()
            Transfers.save(context)
            have = 0L
        }
        val target = uri
        t.startMeasuring(have)
        api.download(
            t.remotePath,
            have,
            openOutput = { append ->
                resolver.openOutputStream(target, if (append) "wa" else "wt")
                    ?: throw IOException("Cannot write the file")
            },
            isCancelled = halt,
            onProgress = progress(t)
        )
        resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    /** A hidden, unfinished file that becomes visible once the download completes. */
    private fun createFile(context: Context, t: Transfer): Uri {
        // The photo and video folders only accept their own kind of file
        val dest = when {
            t.dest == DownloadDest.PICTURES && !isImage(t.name) -> DownloadDest.DOWNLOADS
            t.dest == DownloadDest.MOVIES && !isVideoFile(t.name) -> DownloadDest.DOWNLOADS
            else -> t.dest
        }
        val collection = when (dest) {
            DownloadDest.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            DownloadDest.PICTURES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            DownloadDest.MOVIES -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, t.name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dest.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(collection, values) ?: throw IOException("Cannot create the file")
    }
}
