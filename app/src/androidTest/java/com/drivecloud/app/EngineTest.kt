package com.drivecloud.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.OfflineCache
import com.drivecloud.app.data.Server
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.transfer.Transfer
import com.drivecloud.app.transfer.TransferState
import com.drivecloud.app.transfer.Transfers
import com.drivecloud.app.ui.DownloadDest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/**
 * Runs the phone's side against a throwaway server on the PC. Start the server, forward its port with
 * `adb reverse tcp:8765 tcp:8765`, and pass the pairing code as the "code" argument. Skipped otherwise.
 */
@RunWith(AndroidJUnit4::class)
class EngineTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun waitFor(what: String, seconds: Int = 90, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "Timed out waiting for $what" }
            Thread.sleep(100)
        }
    }

    private fun newest(name: String): Transfer = Transfers.all().first { it.name == name }

    @Test
    fun pairManageTransferAndResume() {
        val code = InstrumentationRegistry.getArguments().getString("code")
        assumeTrue("No test server", code != null)
        Transfers.init(context)
        val before = Servers.current.id
        val made = mutableListOf<Transfer>()
        val draft = Server(id = "enginetest", name = "test", url = "http://127.0.0.1:8765")
        try {
            val server = CloudApi { draft }.pair(code!!, "Engine test")
            Servers.save(server)
            Servers.select(server.id)
            val api = CloudApi { server }

            assertTrue(api.ping())
            assertEquals("owner", api.info().role)

            // Folders, rename, move, trash
            api.newFolder("", "Work")
            api.newFolder("Work", "Sub")
            api.rename("hello.txt", "greeting.txt")
            api.move("greeting.txt", "Work")
            assertEquals(listOf("Sub", "greeting.txt"), api.list("Work").map { it.name })
            assertEquals("Work/greeting.txt", api.search("greet").results.single().path)
            api.delete("Work")
            val trashed = api.trash().single()
            assertEquals("Work", trashed.name)
            api.restore(trashed.id)
            assertEquals(2, api.list("Work").size)
            assertTrue(api.stats(true).total > 0)
            assertTrue(api.activity().any { it.action == "restored" })

            // Offline copy of a listing
            OfflineCache.saveListing(context, server, "Work", api.list("Work"))
            assertEquals(2, OfflineCache.loadListing(context, server, "Work")!!.entries.size)
            assertEquals("Work/greeting.txt", OfflineCache.search(context, server, "greet").single().path)

            // Upload through the background worker
            val bytes = Random(1).nextBytes(3_000_000)
            val small = File(context.cacheDir, "engine-small.bin").apply { writeBytes(bytes) }
            Transfers.upload(context, listOf(Uri.fromFile(small)), "Test Uploads")
            waitFor("the small upload to be queued") { Transfers.all().any { it.name == small.name } }
            val up = newest(small.name).also { made.add(it) }
            waitFor("the small upload") { up.done || up.failed }
            assertEquals(up.status, TransferState.DONE, up.state)
            assertArrayEquals(bytes, api.view("Test Uploads/${small.name}"))

            // Pause half way, then carry on from the same place
            val big = File(context.cacheDir, "engine-big.bin")
            big.outputStream().use { out -> repeat(96) { out.write(Random(it).nextBytes(1024 * 1024)) } }
            Transfers.upload(context, listOf(Uri.fromFile(big)), "Test Uploads")
            waitFor("the big upload to be queued") { Transfers.all().any { it.name == big.name } }
            val large = newest(big.name).also { made.add(it) }
            waitFor("the big upload to move") { large.progress > 0.02f || large.done }
            Transfers.pause(context, large)
            Thread.sleep(2_000)
            assumeTrue("Upload finished before it could be paused", large.state == TransferState.PAUSED)
            val partial = api.uploadStatus(large.remotePath, large.id, big.length(), large.modified)
            assertTrue("Nothing kept on the PC", !partial.complete && partial.offset > 0)
            android.util.Log.i("DriveCloud", "test: resuming at ${large.progress}")
            Transfers.resume(context, large)
            // Hammer it: pausing and resuming faster than a running copy can notice
            repeat(3) {
                Thread.sleep(150L * it)
                Transfers.pause(context, large)
                Thread.sleep(20)
                Transfers.resume(context, large)
            }
            var ticks = 0
            waitFor("the resumed upload", 60) {
                if (ticks++ % 30 == 0) android.util.Log.i("DriveCloud", "test: ${large.state} ${large.progress} ${large.note}")
                large.done || large.failed
            }
            assertEquals(large.status, TransferState.DONE, large.state)
            assertEquals(big.length(), api.list("Test Uploads").first { it.name == big.name }.size)

            // Automatic backup: finds new media by album, and skips what came from the drive
            val since = System.currentTimeMillis() / 1000 - 1
            fun picture(folder: String, name: String): Uri {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                context.contentResolver.openOutputStream(uri)!!.use { it.write(Random(7).nextBytes(20_000)) }
                return uri
            }
            val mine = picture("Pictures/EngineAlbum", "engine-backup.jpg")
            val fromDrive = picture("Pictures/DriveCloud", "engine-downloaded.jpg")
            try {
                val found = Camera.find(context, since, false).map { it.source.name to it.album }
                assertTrue("Not found: $found", "engine-backup.jpg" to "EngineAlbum" in found)
                assertTrue("Downloaded file picked up", found.none { it.first == "engine-downloaded.jpg" })
                assertTrue(Camera.find(context, since, true).none { it.source.name == "engine-backup.jpg" })

                val media = Camera.find(context, since, false).first { it.source.name == "engine-backup.jpg" }
                Transfers.backup(context, listOf(media.source to "Phone Backup/${media.album}"), server.id, "")
                val queued = newest("engine-backup.jpg").also { made.add(it) }
                com.drivecloud.app.transfer.Scheduler.kick(context)
                waitFor("the backup") { queued.done || queued.failed || queued.state == TransferState.WAITING }
                assertEquals(queued.status, TransferState.DONE, queued.state)
                assertEquals(listOf("engine-backup.jpg"), api.list("Phone Backup/EngineAlbum").map { it.name })
            } finally {
                context.contentResolver.delete(mine, null, null)
                context.contentResolver.delete(fromDrive, null, null)
            }

            // Download into the phone's Downloads folder
            Transfers.download(context, "Test Uploads/${small.name}", DownloadDest.DOWNLOADS)
            val down = newest(small.name).also { made.add(it) }
            waitFor("the download") { down.done || down.failed }
            assertEquals(down.status, TransferState.DONE, down.state)
            context.contentResolver.openInputStream(Uri.parse(down.localUri))!!.use {
                assertArrayEquals(bytes, it.readBytes())
            }
            context.contentResolver.delete(Uri.parse(down.localUri), null, null)
        } finally {
            Transfers.all().filter { it.serverId == "enginetest" }.forEach { Transfers.cancel(context, it) }
            File(context.cacheDir, "engine-small.bin").delete()
            File(context.cacheDir, "engine-big.bin").delete()
            Servers.select(before)
            Servers.remove("enginetest")
            Thread.sleep(1_000)
        }
    }
}
