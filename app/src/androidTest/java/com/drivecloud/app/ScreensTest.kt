package com.drivecloud.app

import android.app.Application
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Server
import com.drivecloud.app.data.Servers
import com.drivecloud.app.smart.Category
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.DriveCloudApp
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.screens.Guide
import com.drivecloud.app.ui.theme.AccentChoice
import com.drivecloud.app.ui.theme.DriveCloudTheme
import com.drivecloud.app.ui.theme.Look
import com.drivecloud.app.ui.theme.ThemeChoice
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Draws each screen into an off-screen surface and saves a picture of it, using the throwaway server.
 * Nothing appears on the phone's display. Skipped without the "shots" argument.
 */
@RunWith(AndroidJUnit4::class)
class ScreensTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    private class Host : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner,
        OnBackPressedDispatcherOwner, ActivityResultRegistryOwner {
        val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        override val viewModelStore = ViewModelStore()
        override val onBackPressedDispatcher = OnBackPressedDispatcher()
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
            }
        }

        init {
            saved.performAttach()
            saved.performRestore(null)
        }
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test
    fun drawEveryScreen() {
        val arguments = InstrumentationRegistry.getArguments()
        val code = arguments.getString("code")
        assumeTrue("Screenshots not asked for", arguments.getString("shots") == "yes" && code != null)

        val out = File(context.getExternalFilesDir(null), "shots").apply { deleteRecursively(); mkdirs() }
        Servers.init(context)
        Look.load(context)
        val before = Servers.current.id
        val settings = context.getSharedPreferences("drivecloud", Context.MODE_PRIVATE)
        val asked = settings.getBoolean("backupAsked", false)
        settings.edit().putBoolean("backupAsked", false).commit()
        val oldTheme = Look.theme
        val oldAccent = Look.accent
        val draft = Server(id = "screentest", name = "Test PC", url = "http://127.0.0.1:8765")
        val server = CloudApi { draft }.pair(code!!, "Screen test")
        Servers.save(server)
        Servers.select(server.id)

        val thread = HandlerThread("shots").apply { start() }
        val reader = ImageReader.newInstance(1080, 2340, PixelFormat.RGBA_8888, 3)
        var latest: Bitmap? = null
        reader.setOnImageAvailableListener({ source ->
            source.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val padded = Bitmap.createBitmap(
                    plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888
                )
                padded.copyPixelsFromBuffer(plane.buffer)
                synchronized(reader) { latest = Bitmap.createBitmap(padded, 0, 0, image.width, image.height) }
            }
        }, Handler(thread.looper))

        val display = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "drivecloud-shots", 1080, 2340, 420, reader.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        )
        lateinit var host: Host
        var presentation: Presentation? = null
        var vm: CloudViewModel? = null
        var guide by mutableStateOf(false)
        try {
            main {
                host = Host()
                Look.set(context, theme = ThemeChoice.DARK, accent = AccentChoice.SKY)
                host.registry.currentState = Lifecycle.State.RESUMED
                vm = CloudViewModel(context.applicationContext as Application)
                val window = Presentation(context, display.display)
                val view = ComposeView(window.context)
                window.window!!.decorView.apply {
                    setViewTreeLifecycleOwner(host)
                    setViewTreeViewModelStoreOwner(host)
                    setViewTreeSavedStateRegistryOwner(host)
                    setViewTreeOnBackPressedDispatcherOwner(host)
                }
                view.setContent {
                    CompositionLocalProvider(
                        LocalOnBackPressedDispatcherOwner provides host,
                        LocalActivityResultRegistryOwner provides host
                    ) {
                        DriveCloudTheme {
                            if (guide) Guide {} else DriveCloudApp(vm!!)
                        }
                    }
                }
                window.setContentView(view)
                window.show()
                presentation = window
            }

            fun shot(name: String, wait: Long = 2500, change: () -> Unit) {
                main(change)
                Thread.sleep(wait)
                val picture = synchronized(reader) { latest }
                assertTrue("Nothing was drawn for $name", picture != null)
                File(out, "$name.png").outputStream().use {
                    Bitmap.createScaledBitmap(picture!!, 540, 1170, true).compress(Bitmap.CompressFormat.PNG, 90, it)
                }
            }

            val model = vm!!
            shot("00-offer", 5000) { model.tab = 0 }
            shot("01-files") { model.prefs.setBackupAsked() }
            shot("02-folder") { model.openPath("Holiday") }
            shot("02c-photos", 5000) { model.openPath(""); model.filesFilter = 1 }
            shot("02d-pdfs", 3000) { model.filesFilter = 3 }
            shot("02e-back", 1000) { model.filesFilter = 0; model.openPath("Holiday") }
            shot("02b-viewer") {
                model.viewer = ViewerState(listOf(Photo("lake.jpg", "Holiday/lake.jpg")), 0)
            }
            shot("03-smart", 9000) { model.viewer = null; model.openPath(""); model.tab = 1 }
            shot("04-smart-category") {
                model.smartCategory = Category.entries.firstOrNull { model.library.filesIn(it).isNotEmpty() }
            }
            shot("05-downloads") { model.smartCategory = null; model.tab = 2; model.transferSection = 1; model.download("Holiday/beach.jpg") }
            shot("06-uploads") { model.transferSection = 2 }
            shot("07-backup") { model.transferSection = 3 }
            shot("08-storage", 4000) { model.tab = 3 }
            shot("09-settings") { model.tab = 4 }
            shot("10-pdf", 4000) { model.pdf = "Manual.pdf" }
            shot("11-search", 3000) { model.pdf = null; model.page = Page.SEARCH }
            shot("12-trash") { model.page = Page.TRASH }
            shot("13-connect") { model.page = Page.CONNECT }
            shot("14-light-files", 4000) {
                model.page = Page.NONE
                Look.set(context, theme = ThemeChoice.LIGHT, accent = AccentChoice.VIOLET)
                model.tab = 0
            }
            shot("15-light-smart", 4000) { model.tab = 1 }
            shot("16-light-backup") { model.tab = 2 }
            shot("17-guide", 2000) { guide = true }
        } finally {
            main {
                presentation?.dismiss()
                host.registry.currentState = Lifecycle.State.DESTROYED
                host.viewModelStore.clear()
                Look.set(context, theme = oldTheme, accent = oldAccent)
                vm?.let { model -> com.drivecloud.app.transfer.Transfers.all()
                    .filter { it.serverId == "screentest" || it.serverId == "enginetest" }.forEach { model.cancel(it) } }
            }
            display.release()
            thread.quitSafely()
            settings.edit().putBoolean("backupAsked", asked).commit()
            Servers.select(before)
            Servers.remove("screentest")
        }
    }
}
