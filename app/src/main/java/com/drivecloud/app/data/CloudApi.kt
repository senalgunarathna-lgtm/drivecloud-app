package com.drivecloud.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Entry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Double
)

/** A search result: the entry plus where it is. */
data class Found(val path: String, val entry: Entry)

data class SearchResult(val results: List<Found>, val partial: Boolean, val total: Int = results.size)

data class BigFile(val path: String, val size: Long)

data class DriveStats(
    val total: Long,
    val free: Long,
    val photos: Long,
    val videos: Long,
    val audio: Long,
    val documents: Long,
    val other: Long,
    val files: Int,
    val folders: Int,
    val partial: Boolean,
    val largest: List<BigFile>
)

data class TrashItem(
    val id: String,
    val name: String,
    val original: String,
    val size: Long,
    val isDirectory: Boolean,
    val deletedAt: Double
)

data class Activity(val time: Double, val device: String, val action: String, val path: String, val size: Long)

data class MediaFile(val path: String, val size: Long, val modified: Double)

data class MediaList(
    val images: List<MediaFile>,
    val videos: List<MediaFile>,
    val pdfs: List<MediaFile>,
    val partial: Boolean
)

data class ServerInfo(val name: String, val paired: Boolean, val role: String, val drives: List<Drive>)

data class UploadStatus(val complete: Boolean, val offset: Long)

/** The PC answered, but said no. */
class ApiException(val code: Int, message: String) : IOException(message)

/** Talks to the Drive Cloud app on the PC. Every call blocks, so use it off the main thread. */
class CloudApi(private val server: () -> Server) {

    private val bufferSize = 256 * 1024

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun address(endpoint: String, params: Array<out Pair<String, String>>): String {
        val query = params.joinToString("&") { "${it.first}=${encode(it.second)}" }
        return server().url.trimEnd('/') + endpoint + if (query.isEmpty()) "" else "?$query"
    }

    fun headers(): Map<String, String> = buildMap {
        val s = server()
        if (s.token.isNotEmpty()) put("Authorization", "Bearer ${s.token}")
        if (s.drive.isNotEmpty()) put("X-Drive", s.drive)
    }

    /** Address for the video player, which fetches the bytes itself. */
    fun mediaUrl(path: String): String = address("/api/download", arrayOf("path" to path, "purpose" to "view"))

    private fun open(endpoint: String, vararg params: Pair<String, String>): HttpURLConnection =
        (URL(address(endpoint, params)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 60_000
            headers().forEach { (k, v) -> setRequestProperty(k, v) }
        }

    private fun ensureOk(conn: HttpURLConnection) {
        val code = conn.responseCode
        if (code !in 200..299) {
            val message = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw ApiException(code, message.ifBlank { "Server error $code" })
        }
    }

    private fun <T> request(conn: HttpURLConnection, read: (HttpURLConnection) -> T): T =
        try {
            ensureOk(conn)
            read(conn)
        } finally {
            conn.disconnect()
        }

    private fun text(endpoint: String, vararg params: Pair<String, String>): String =
        request(open(endpoint, *params)) { c -> c.inputStream.bufferedReader().use { it.readText() } }

    private fun post(endpoint: String, vararg params: Pair<String, String>): String {
        val conn = open(endpoint, *params).apply {
            requestMethod = "POST"
            doOutput = true
            setFixedLengthStreamingMode(0)
        }
        return request(conn) { c -> c.inputStream.bufferedReader().use { it.readText() } }
    }

    // ---- connection

    fun ping(): Boolean {
        val conn = runCatching { open("/api/ping") }.getOrNull() ?: return false
        return try {
            conn.connectTimeout = 5_000
            conn.responseCode == 200
        } catch (e: IOException) {
            false
        } finally {
            conn.disconnect()
        }
    }

    fun info(): ServerInfo {
        val o = JSONObject(text("/api/info"))
        val drives = o.optJSONArray("drives") ?: JSONArray()
        return ServerInfo(
            name = o.optString("name", "PC"),
            paired = o.optBoolean("paired", true),
            role = o.optString("role", "owner"),
            drives = objects(drives) { Drive(it.getString("id"), it.getString("label")) }
        )
    }

    /** Exchanges a code shown on the PC for this phone's own key. */
    fun pair(code: String, deviceName: String): Server {
        val conn = open("/api/pair").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val body = JSONObject().put("code", code).put("name", deviceName).toString().toByteArray()
        return try {
            conn.outputStream.use { it.write(body) }
            ensureOk(conn)
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val left = o.optLong("secondsLeft")
            server().copy(
                name = o.optString("name", "PC"), token = o.getString("token"), role = o.getString("role"),
                expiresAt = if (left > 0) System.currentTimeMillis() + left * 1000 else 0
            )
        } finally {
            conn.disconnect()
        }
    }

    // ---- reading

    private fun entry(o: JSONObject) = Entry(
        name = o.getString("name"),
        isDirectory = o.getBoolean("isDirectory"),
        size = o.getLong("size"),
        modified = o.getDouble("modified")
    )

    private fun <T> objects(array: JSONArray, map: (JSONObject) -> T): List<T> =
        List(array.length()) { map(array.getJSONObject(it)) }

    fun list(path: String): List<Entry> = objects(JSONArray(text("/api/list", "path" to path)), ::entry)

    /** Every word of [query] must match. [kind] limits it to photos, videos, folders and so on. */
    fun search(query: String, kind: String = ""): SearchResult {
        val o = JSONObject(text("/api/search", "q" to query, "kind" to kind))
        val found = objects(o.getJSONArray("results")) { Found(it.getString("path"), entry(it)) }
        return SearchResult(found, o.optBoolean("partial"), o.optInt("total", found.size))
    }

    /** Numbers for the whole drive, or for [path] and everything inside it. */
    fun stats(fresh: Boolean, path: String = ""): DriveStats {
        val o = JSONObject(text("/api/stats", "path" to path, "fresh" to if (fresh) "1" else "0"))
        val c = o.getJSONObject("categories")
        return DriveStats(
            total = o.getLong("total"),
            free = o.getLong("free"),
            photos = c.optLong("photos"),
            videos = c.optLong("videos"),
            audio = c.optLong("audio"),
            documents = c.optLong("documents"),
            other = c.optLong("other"),
            files = o.optInt("files"),
            folders = o.optInt("folders"),
            partial = o.optBoolean("partial"),
            largest = objects(o.getJSONArray("largest")) { BigFile(it.getString("path"), it.getLong("size")) }
        )
    }

    /** Every photo, video and PDF on the drive. */
    fun media(): MediaList {
        val o = JSONObject(text("/api/media"))
        fun files(name: String) = objects(o.getJSONArray(name)) {
            MediaFile(it.getString("path"), it.getLong("size"), it.getDouble("modified"))
        }
        return MediaList(files("images"), files("videos"), files("pdfs"), o.optBoolean("partial"))
    }

    /** The PC's sorting of the photos, as it sends it: it is also saved on the phone as it is. */
    fun smart(): String = text("/api/smart")

    fun thumb(path: String): ByteArray =
        request(open("/api/thumb", "path" to path)) { c -> c.inputStream.use { it.readBytes() } }

    /** The whole file, for showing on screen. */
    fun view(path: String): ByteArray =
        request(open("/api/download", "path" to path, "purpose" to "view")) { c -> c.inputStream.use { it.readBytes() } }

    /**
     * Downloads from byte [offset] onwards. [openOutput] is told whether to add to what is already
     * there; it is false when the file must be written from the beginning.
     */
    fun download(
        path: String,
        offset: Long,
        openOutput: (append: Boolean) -> OutputStream,
        isCancelled: () -> Boolean,
        onProgress: (done: Long, total: Long) -> Unit,
        viewing: Boolean = false  // shown on screen, not kept: allowed with a watch pass
    ) {
        val conn = if (viewing) open("/api/download", "path" to path, "purpose" to "view")
        else open("/api/download", "path" to path)
        if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
        try {
            val code = conn.responseCode
            if (code == 416) {
                val total = conn.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull()
                if (total == offset) return  // already complete
                openOutput(false).close()
                throw IOException("The file changed, starting again")
            }
            ensureOk(conn)
            val resumed = code == 206
            val start = if (resumed) offset else 0L
            val length = conn.contentLengthLong
            val total = if (length >= 0) start + length else -1L
            conn.inputStream.use { input ->
                openOutput(resumed).use { out -> copy(input, out, start, total, isCancelled, onProgress) }
            }
        } finally {
            conn.disconnect()
        }
    }

    // ---- uploading

    private fun uploadParams(path: String, id: String, modified: Double) =
        arrayOf("path" to path, "id" to id, "modified" to modified.toLong().toString())

    fun uploadStatus(path: String, id: String, size: Long, modified: Double): UploadStatus {
        val o = JSONObject(
            text("/api/upload/status", *uploadParams(path, id, modified), "size" to size.toString())
        )
        return UploadStatus(o.getBoolean("complete"), o.getLong("offset"))
    }

    /** Sends [input], which must already be positioned at [offset]. */
    fun upload(
        path: String,
        id: String,
        input: InputStream,
        offset: Long,
        total: Long,
        modified: Double,
        isCancelled: () -> Boolean,
        onProgress: (done: Long, total: Long) -> Unit
    ) {
        val conn = open(
            "/api/upload", *uploadParams(path, id, modified),
            "offset" to offset.toString(), "total" to total.toString()
        ).apply {
            doOutput = true
            requestMethod = "POST"
            setFixedLengthStreamingMode(total - offset)
            setRequestProperty("Content-Type", "application/octet-stream")
        }
        try {
            conn.outputStream.use { out -> copy(input, out, offset, total, isCancelled, onProgress) }
            ensureOk(conn)
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            if (!o.getBoolean("complete")) throw IOException("The upload was cut short")
        } finally {
            conn.disconnect()
        }
    }

    fun cancelUpload(path: String, id: String) {
        post("/api/upload/cancel", "path" to path, "id" to id)
    }

    // ---- managing

    fun newFolder(path: String, name: String) {
        post("/api/folder", "path" to path, "name" to name)
    }

    fun rename(path: String, to: String) {
        post("/api/rename", "path" to path, "to" to to)
    }

    fun move(path: String, toFolder: String) {
        post("/api/move", "path" to path, "to" to toFolder)
    }

    fun delete(path: String) {
        post("/api/delete", "path" to path)
    }

    fun trash(): List<TrashItem> = objects(JSONArray(text("/api/trash"))) {
        TrashItem(
            it.getString("id"), it.getString("name"), it.getString("original"),
            it.getLong("size"), it.getBoolean("isDirectory"), it.getDouble("deletedAt")
        )
    }

    fun restore(id: String) {
        post("/api/trash/restore", "id" to id)
    }

    /** Removes one item from the trash for good, or everything when [id] is null. */
    fun erase(id: String?) {
        if (id == null) post("/api/trash/erase", "all" to "1") else post("/api/trash/erase", "id" to id)
    }

    fun activity(): List<Activity> = objects(JSONArray(text("/api/activity", "limit" to "200"))) {
        Activity(
            it.getDouble("time"), it.getString("device"), it.getString("action"),
            it.getString("path"), it.optLong("size")
        )
    }

    /** Copies data in large blocks. Progress is reported each time another 0.1% is done. */
    private fun copy(
        input: InputStream,
        out: OutputStream,
        start: Long,
        total: Long,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ) {
        val buffer = ByteArray(bufferSize)
        var done = start
        var lastStep = -1L
        while (true) {
            if (isCancelled()) throw IOException("Stopped")
            val wanted = if (total > 0) minOf(buffer.size.toLong(), total - done).toInt() else buffer.size
            if (wanted <= 0) break
            val read = input.read(buffer, 0, wanted)
            if (read == -1) break
            out.write(buffer, 0, read)
            done += read
            if (total > 0) {
                val step = done * 1000 / total
                if (step != lastStep) {
                    lastStep = step
                    onProgress(done, total)
                }
            }
        }
        out.flush()
        if (total > 0 && done < total) throw IOException("The connection was lost")
    }
}
