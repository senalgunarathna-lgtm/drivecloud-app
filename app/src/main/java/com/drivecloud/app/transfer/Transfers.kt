package com.drivecloud.app.transfer

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.ui.DownloadDest
import com.drivecloud.app.ui.components.formatSize
import com.drivecloud.app.ui.components.timeLeft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class TransferState { QUEUED, RUNNING, PAUSED, WAITING, DONE, FAILED }

/** One upload or download. Saved to disk, so it carries on after the app is closed. */
class Transfer(
    val id: String,
    val name: String,
    val isUpload: Boolean,
    val serverId: String,
    val drive: String,
    val remotePath: String,
    /** "manual", "share" or "backup" */
    val source: String = "manual",
    val dest: DownloadDest = DownloadDest.DOWNLOADS
) {
    /** What is being uploaded, or the file a download is being written to. */
    @Volatile var localUri: String = ""
    /** A private copy of a shared file, removed once it is uploaded. */
    @Volatile var staged: String = ""
    /** Last-changed time of the original, in seconds. */
    var modified: Double = 0.0
    var attempts = 0
    /** Changes each time a worker takes the item, so an older copy knows to leave it alone. */
    @Volatile var run = 0

    var state by mutableStateOf(TransferState.QUEUED)
    var progress by mutableFloatStateOf(0f)
    var total by mutableLongStateOf(0L)
    var note by mutableStateOf("")

    /** Bytes per second, measured while running. */
    var speed by mutableFloatStateOf(0f)
    private var sampledAt = 0L
    private var sampledBytes = 0L
    private var countedBytes = 0L

    /** Call before copying starts, with how much is already there. */
    fun startMeasuring(done: Long) {
        sampledAt = SystemClock.elapsedRealtime()
        sampledBytes = done
        countedBytes = done
        speed = 0f
    }

    fun measure(done: Long, size: Long) {
        total = size
        progress = done.toFloat() / size
        if (done > countedBytes) Transfers.moved(done - countedBytes)
        countedBytes = done
        val now = SystemClock.elapsedRealtime()
        val gap = now - sampledAt
        if (gap >= 700) {
            val rate = (done - sampledBytes) * 1000f / gap
            // Smoothed, so the number doesn't jump about
            speed = if (speed == 0f) rate else speed * 0.6f + rate * 0.4f
            sampledAt = now
            sampledBytes = done
        }
    }

    val done: Boolean get() = state == TransferState.DONE
    val failed: Boolean get() = state == TransferState.FAILED
    val paused: Boolean get() = state == TransferState.PAUSED

    /** True while bytes are moving or about to. */
    val active: Boolean get() = state == TransferState.RUNNING || state == TransferState.QUEUED

    val status: String
        get() = when (state) {
            TransferState.QUEUED -> "Waiting…"
            TransferState.RUNNING -> if (isUpload) "Uploading…" else "Downloading…"
            TransferState.PAUSED -> "Paused"
            TransferState.WAITING -> note.ifEmpty { "Waiting for your PC…" }
            TransferState.DONE -> note.ifEmpty { if (isUpload) "Uploaded" else "Saved to ${dest.label}" }
            TransferState.FAILED -> "Failed: $note"
        }
}

/** A file chosen for upload. */
data class Source(val uri: Uri, val name: String, val size: Long, val modified: Double)

/** The queue of transfers, shared by the screens and the background worker. */
object Transfers {

    val items = mutableStateListOf<Transfer>()

    /** Goes up each time a transfer the user started finishes. Drives the fly-to-dock animation. */
    var doneCount by mutableIntStateOf(0)

    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loaded = false

    /** True while the worker is taking items from the queue. Guarded by the object lock. */
    var workerActive = false

    /** Files finished since the queue last started, for the progress notice. */
    @Volatile
    var finishedInBatch = 0

    /** Bytes per second across everything being copied, which also works for many small files. */
    var speed by mutableFloatStateOf(0f)
        private set
    private var meterAt = 0L
    private var meterBytes = 0L

    @Synchronized
    fun moved(bytes: Long) {
        val now = SystemClock.elapsedRealtime()
        // After a pause the old measurement says nothing about now
        if (now - meterAt > 5_000) {
            meterAt = now
            meterBytes = 0
        }
        meterBytes += bytes
        val gap = now - meterAt
        if (gap >= 1_000) {
            val rate = meterBytes * 1000f / gap
            speed = if (speed == 0f) rate else speed * 0.5f + rate * 0.5f
            meterAt = now
            meterBytes = 0
        }
    }

    /** "8.2 MB/s · 3 min left" for everything still to do, or null when nothing is moving. */
    fun overall(): String? {
        val list = all()
        if (speed <= 0f || list.none { it.state == TransferState.RUNNING }) return null
        val left = list.filter { it.active }.sumOf { ((1f - it.progress) * it.total).toLong().coerceAtLeast(0) }
        return "${formatSize(speed.toLong())}/s · ${timeLeft(left / speed)}"
    }

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        loaded = true
        Servers.init(context)
        runCatching {
            val array = JSONArray(file(context).readText())
            for (i in 0 until array.length()) {
                val saved = fromJson(array.getJSONObject(i))
                // A transfer for a PC that has since been removed can never run
                if (saved.done || Servers.find(saved.serverId) != null) items.add(saved)
            }
        }
        // One-time clean-up: drop the backup queue built before the PC was asked what it already has.
        // Backup then asks the PC again and queues only what is missing.
        val flags = context.getSharedPreferences("drivecloud_backup", Context.MODE_PRIVATE)
        if (!flags.getBoolean("queue_cleared_v2", false)) {
            items.removeAll { it.source == "backup" && !it.done && it.state != TransferState.RUNNING }
            saveNow(context)
            Camera.reset(context)
            flags.edit().putBoolean("queue_cleared_v2", true).apply()
        }
    }

    private fun file(context: Context) = File(context.filesDir, "transfers.json")

    private fun stagingDir(context: Context) = File(context.filesDir, "staging").apply { mkdirs() }

    /**
     * A copy that is safe to walk through from any code outside the screens. Reading [items]
     * directly there can crash if something is added at the same moment.
     */
    @Synchronized
    fun all(): List<Transfer> = items.toList()

    private var savePending = false

    /**
     * Saves soon. Several changes close together become one write, which matters
     * when backup has thousands of files queued.
     */
    fun save(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (savePending) return
            savePending = true
        }
        io.launch {
            // A long queue is a big file to rewrite, so do it less often
            delay(if (items.size > 500) 6_000L else 1_500L)
            saveNow(app)
        }
    }

    @Synchronized
    fun saveNow(context: Context) {
        savePending = false
        // Keep the last few finished ones for the list, everything unfinished always
        var finished = 0
        items.removeAll { it.done && ++finished > 40 }
        val array = JSONArray()
        items.forEach { array.put(toJson(it)) }
        runCatching {
            val tmp = File(context.filesDir, "transfers.json.tmp")
            tmp.writeText(array.toString())
            tmp.renameTo(file(context))
        }
    }

    /** Items a copy is still working on, even if it has been told to stop. */
    private val busy = mutableSetOf<String>()

    /** Takes the next item for the worker to run. Never one an older copy has not let go of. */
    @Synchronized
    fun claim(): Transfer? {
        fun ready(t: Transfer) = t.state == TransferState.QUEUED && t.id !in busy
        // What the user asked for goes first; a long backup must not hold it up
        val next = items.lastOrNull { ready(it) && it.source != "backup" } ?: items.lastOrNull(::ready)
        return next?.also {
            it.state = TransferState.RUNNING
            it.run++
            busy.add(it.id)
        }
    }

    @Synchronized
    fun letGo(t: Transfer) {
        busy.remove(t.id)
    }

    @Synchronized
    fun hasQueued(): Boolean = items.any { it.state == TransferState.QUEUED }

    @Synchronized
    fun countDone() {
        doneCount++
    }

    @Synchronized
    fun hasRunning(): Boolean = items.any { it.state == TransferState.RUNNING }

    /** Items left over from a stopped run, or waiting for the PC, get another go. */
    @Synchronized
    fun requeueStalled() {
        items.forEach {
            if (it.state == TransferState.WAITING || it.state == TransferState.RUNNING && it.id !in busy) {
                it.state = TransferState.QUEUED
            }
        }
    }

    // ---- adding

    fun download(context: Context, remotePath: String, dest: DownloadDest) {
        val server = Servers.current
        val t = Transfer(
            UUID.randomUUID().toString(), remotePath.substringAfterLast('/'), false,
            server.id, server.drive, remotePath, dest = dest
        )
        synchronized(this) { items.add(0, t) }
        save(context)
        Scheduler.kick(context)
    }

    /** Uploads files picked in the app or shared from another one. */
    fun upload(context: Context, uris: List<Uri>, folder: String, source: String = "manual", onQueued: () -> Unit = {}) {
        val app = context.applicationContext
        val server = Servers.current
        io.launch {
            uris.forEach { uri ->
                val id = UUID.randomUUID().toString()
                val found = describe(app, uri)
                val t = Transfer(id, found.name, true, server.id, server.drive, "$folder/${found.name}", source)
                t.modified = found.modified
                t.total = found.size

                // Keep our own right to read the file, or take a copy if the other app won't give one
                val kept = source != "share" && runCatching {
                    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isSuccess
                if (kept) {
                    t.localUri = uri.toString()
                } else {
                    val copy = File(stagingDir(app), id)
                    runCatching {
                        app.contentResolver.openInputStream(uri)!!.use { input ->
                            copy.outputStream().use { input.copyTo(it) }
                        }
                    }.onSuccess {
                        t.staged = copy.absolutePath
                        t.total = copy.length()
                    }.onFailure {
                        copy.delete()
                        t.state = TransferState.FAILED
                        t.note = "Could not read the file"
                    }
                }
                synchronized(this@Transfers) { items.add(0, t) }
            }
            save(app)
            Scheduler.kick(app)
            onQueued()
        }
    }

    /** Automatic backup: queues many files at once, each with the folder it goes to. */
    fun backup(context: Context, files: List<Pair<Source, String>>, serverId: String, drive: String) {
        if (files.isEmpty()) return
        synchronized(this) {
            items.addAll(0, files.map { (f, folder) ->
                Transfer(
                    UUID.randomUUID().toString(), f.name, true, serverId, drive, "$folder/${f.name}", "backup"
                ).also {
                    it.localUri = f.uri.toString()
                    it.modified = f.modified
                    it.total = f.size
                }
            })
        }
        // Written at once: these are about to be marked as picked up
        saveNow(context)
    }

    /** Finds a file's name, size and date. Whatever happens, the name ends in the right extension. */
    private fun describe(context: Context, uri: Uri): Source {
        var name = if (uri.scheme == "file") uri.lastPathSegment else null
        var size = -1L
        var modified = 0.0
        var taken = 0L

        // Some apps refuse a question about columns they don't have, so each is asked on its own
        fun <T> ask(column: String, read: (android.database.Cursor, Int) -> T): T? = runCatching {
            context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
                val index = c.getColumnIndex(column)
                if (index >= 0 && c.moveToFirst() && !c.isNull(index)) read(c, index) else null
            }
        }.getOrNull()

        ask(OpenableColumns.DISPLAY_NAME) { c, i -> c.getString(i) }?.let { name = it }
        ask(OpenableColumns.SIZE) { c, i -> c.getLong(i) }?.let { size = it }
        ask(MediaStore.MediaColumns.DATE_MODIFIED) { c, i -> c.getLong(i) }?.let { modified = it.toDouble() }
        ask("last_modified") { c, i -> c.getLong(i) }?.let { modified = it / 1000.0 }
        ask(MediaStore.MediaColumns.DATE_TAKEN) { c, i -> c.getLong(i) }?.let { taken = it }

        val extension = context.contentResolver.getType(uri)
            ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        var result = name?.takeIf { it.isNotBlank() }?.replace('/', '_')?.replace('\\', '_')
        // The photo picker hands out bare numbers for names, which mean nothing on the drive
        val numbered = result?.substringBeforeLast('.')?.all { it.isDigit() } == true
        if (result == null || numbered) {
            val time = if (taken > 0) taken else System.currentTimeMillis()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(time))
            val kind = if (context.contentResolver.getType(uri)?.startsWith("video") == true) "VID" else "IMG"
            val old = result
            result = if (old == null) "${kind}_$stamp" else "${kind}_${stamp}_$old"
        }
        if ('.' !in result && extension != null) result = "$result.$extension"
        return Source(uri, result, size, modified)
    }

    // ---- controlling

    fun pause(context: Context, t: Transfer) {
        t.state = TransferState.PAUSED
        save(context)
    }

    fun resume(context: Context, t: Transfer) {
        t.attempts = 0
        t.note = ""
        t.state = TransferState.QUEUED
        save(context)
        Scheduler.kick(context)
    }

    fun pauseAll(context: Context) {
        all().filter { it.active || it.state == TransferState.WAITING }
            .forEach { it.state = TransferState.PAUSED }
        save(context)
    }

    /** Stops a transfer and removes it, along with any half-finished file. */
    fun cancel(context: Context, t: Transfer) {
        val unfinished = !t.done
        synchronized(this) { items.remove(t) }
        t.state = TransferState.PAUSED  // tells a running copy to stop
        val app = context.applicationContext
        save(app)
        io.launch {
            release(app, t)
            if (!unfinished) return@launch
            if (t.isUpload) {
                val server = Servers.find(t.serverId) ?: return@launch
                runCatching { CloudApi { server.copy(drive = t.drive) }.cancelUpload(t.remotePath, t.id) }
            } else if (t.localUri.isNotEmpty()) {
                runCatching { app.contentResolver.delete(Uri.parse(t.localUri), null, null) }
            }
        }
    }

    /** Gives back anything held for an upload. */
    fun release(context: Context, t: Transfer) {
        if (t.staged.isNotEmpty()) File(t.staged).delete()
        if (t.isUpload && t.localUri.isNotEmpty() && t.source != "backup") {
            val uri = Uri.parse(t.localUri)
            // Another queued upload may be reading the same file
            if (all().none { it !== t && it.localUri == t.localUri && !it.done }) {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }

    // ---- saving

    private fun toJson(t: Transfer) = JSONObject()
        .put("id", t.id).put("name", t.name).put("up", t.isUpload).put("server", t.serverId)
        .put("drive", t.drive).put("path", t.remotePath).put("source", t.source).put("dest", t.dest.name)
        .put("uri", t.localUri).put("staged", t.staged).put("modified", t.modified)
        .put("state", t.state.name).put("progress", t.progress.toDouble()).put("total", t.total).put("note", t.note)

    private fun fromJson(o: JSONObject) = Transfer(
        o.getString("id"), o.getString("name"), o.getBoolean("up"), o.getString("server"),
        o.optString("drive"), o.getString("path"), o.optString("source", "manual"),
        runCatching { DownloadDest.valueOf(o.getString("dest")) }.getOrDefault(DownloadDest.DOWNLOADS)
    ).also {
        it.localUri = o.optString("uri")
        it.staged = o.optString("staged")
        it.modified = o.optDouble("modified", 0.0)
        it.state = TransferState.valueOf(o.getString("state"))
        it.progress = o.optDouble("progress", 0.0).toFloat()
        it.total = o.optLong("total")
        it.note = o.optString("note")
    }
}
