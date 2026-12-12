package com.drivecloud.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Remembers folder listings and thumbnails, so they can be browsed while the PC is off. */
object OfflineCache {

    data class Listing(val path: String, val entries: List<Entry>, val savedAt: Long)

    private fun hash(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun scope(server: Server) = "${server.id}-${server.drive.ifEmpty { "0" }}"

    private fun listingDir(context: Context, server: Server) =
        File(context.filesDir, "listings/${scope(server)}")

    private fun thumbFile(context: Context, server: Server, path: String) =
        File(context.cacheDir, "thumbs/${scope(server)}-${hash(path)}")

    fun saveListing(context: Context, server: Server, path: String, entries: List<Entry>) {
        runCatching {
            val array = JSONArray()
            entries.forEach {
                array.put(
                    JSONObject().put("n", it.name).put("d", it.isDirectory).put("s", it.size).put("m", it.modified)
                )
            }
            val dir = listingDir(context, server).apply { mkdirs() }
            File(dir, hash(path)).writeText(JSONObject().put("path", path).put("entries", array).toString())
        }
    }

    private fun read(file: File): Listing? = runCatching {
        val o = JSONObject(file.readText())
        val array = o.getJSONArray("entries")
        Listing(
            o.getString("path"),
            List(array.length()) {
                val e = array.getJSONObject(it)
                Entry(e.getString("n"), e.getBoolean("d"), e.getLong("s"), e.getDouble("m"))
            },
            file.lastModified()
        )
    }.getOrNull()

    fun loadListing(context: Context, server: Server, path: String): Listing? =
        File(listingDir(context, server), hash(path)).takeIf { it.exists() }?.let(::read)

    /** Searches the folders that have been opened before. Every word must be in the path. */
    fun search(context: Context, server: Server, query: String): List<Found> {
        val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
        return listingDir(context, server).listFiles().orEmpty().mapNotNull(::read).flatMap { listing ->
            listing.entries.map {
                Found(if (listing.path.isEmpty()) it.name else "${listing.path}/${it.name}", it)
            }
        }.filter { found -> words.all { it in found.path.lowercase() } }.take(200)
    }

    fun thumb(context: Context, server: Server, path: String): ByteArray? =
        thumbFile(context, server, path).takeIf { it.exists() }?.readBytes()

    fun saveThumb(context: Context, server: Server, path: String, bytes: ByteArray) {
        runCatching {
            thumbFile(context, server, path).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        }
    }

    /** Called after files are renamed, moved or deleted. */
    fun clearThumbs(context: Context) {
        File(context.cacheDir, "thumbs").deleteRecursively()
    }
}
