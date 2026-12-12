package com.drivecloud.app.smart

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.drivecloud.app.data.MediaFile
import com.drivecloud.app.data.MediaList
import com.drivecloud.app.data.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

enum class Category(val label: String) {
    PEOPLE("People"),
    PETS("Pets and animals"),
    FOOD("Food"),
    NATURE("Nature"),
    VEHICLES("Vehicles"),
    SCREENSHOTS("Screenshots"),
    DOCUMENTS("Documents"),
    OTHER("Other photos"),
    VIDEOS("Videos"),
    PDFS("PDFs")
}

/** What the Smart tab knows about the drive. The PC looks at the photos; the phone keeps its answer. */
class SmartLibrary(private val context: Context) {

    var media by mutableStateOf<MediaList?>(null)
        private set

    val photos = mutableStateMapOf<String, Category>()

    var done by mutableStateOf(0)
        private set
    var total by mutableStateOf(0)
        private set
    var running by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var loadedFor = ""

    private fun scope(server: Server) = "${server.id}-${server.drive.ifEmpty { "0" }}"

    private fun file(server: Server) = File(context.filesDir, "smart-${scope(server)}.json")

    fun filesIn(category: Category): List<MediaFile> = when (category) {
        Category.VIDEOS -> media?.videos.orEmpty()
        Category.PDFS -> media?.pdfs.orEmpty()
        else -> media?.images.orEmpty().filter { photos[it.path] == category }
    }

    /** Puts the PC's answer on screen. [found] supplies the videos and PDFs. */
    private fun show(reply: JSONObject, found: MediaList) {
        val items = reply.getJSONArray("items")
        val images = ArrayList<MediaFile>(items.length())
        val sorted = HashMap<String, Category>(items.length())
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            val path = o.getString("path")
            images.add(MediaFile(path, o.getLong("size"), o.getDouble("modified")))
            sorted[path] = Category.entries.firstOrNull { it.name == o.getString("category") } ?: Category.OTHER
        }
        photos.keys.retainAll(sorted.keys)
        photos.putAll(sorted)
        media = found.copy(images = images)
        done = reply.optInt("done")
        total = reply.optInt("total")
    }

    /**
     * Asks the PC for the sorting, again and again while it is still looking at photos. [current] is
     * checked as it goes, so switching PC or drive stops the waiting.
     */
    suspend fun run(
        server: Server,
        current: () -> Server,
        list: suspend () -> MediaList,
        sorting: suspend () -> String
    ) {
        if (running) return
        running = true
        error = null
        try {
            if (loadedFor != scope(server)) {
                media = null
                photos.clear()
                done = 0
                total = 0
                loadedFor = scope(server)
            }
            // What was saved last time shows at once, and is all there is while the PC is off
            if (media == null) {
                val saved = withContext(Dispatchers.IO) {
                    runCatching { JSONObject(file(server).readText()) }.getOrNull()
                }
                if (saved != null) runCatching { show(saved, MediaList(emptyList(), emptyList(), emptyList(), false)) }
            }
            val found = list()
            var wait = 0
            while (current().id == server.id && current().drive == server.drive) {
                val text = sorting()
                val reply = JSONObject(text)
                if (!reply.optBoolean("available")) {
                    media = found.copy(images = emptyList())
                    error = "Photo sorting isn't set up on your PC"
                    break
                }
                show(reply, found)
                withContext(Dispatchers.IO) { file(server).writeText(text) }
                if (!reply.optBoolean("running")) break
                delay(if (wait++ < 5) 2000L else 5000L)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e.message?.contains("Not found") == true) {
                "Update Drive Cloud on your PC to sort photos"
            } else {
                e.message ?: "Can't reach your PC"
            }
        } finally {
            running = false
        }
    }
}
