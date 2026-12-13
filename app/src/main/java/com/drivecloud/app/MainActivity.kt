package com.drivecloud.app

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.drivecloud.app.auth.AuthManager
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.LinkService
import com.drivecloud.app.ui.AppPrefs
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.DriveCloudApp
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.components.ConfirmDialog
import com.drivecloud.app.ui.screens.Guide
import com.drivecloud.app.ui.screens.LockScreen
import com.drivecloud.app.ui.screens.SignInScreen
import com.drivecloud.app.ui.theme.DriveCloudTheme
import com.drivecloud.app.ui.theme.Look

class MainActivity : ComponentActivity() {
    private val model: CloudViewModel by viewModels()

    /** Files another app asked us to upload, waiting for the user to say yes. */
    private val shared = mutableStateListOf<Uri>()
    private var pairLink by mutableStateOf<Uri?>(null)

    private var openBackup by mutableStateOf(false)
    private var locked by mutableStateOf(false)
    private var leftAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.BLACK),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.BLACK)
        )
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))

        Servers.init(this)
        Look.load(this)
        com.drivecloud.app.ui.Creator.load(this)
        val prefs = AppPrefs(this)
        locked = prefs.appLock
        if (savedInstanceState == null) take(intent)

        setContent {
            // Status bar icons must stay readable on the light theme
            val light = Look.colors.light
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            DriveCloudTheme {
                var signedIn by remember { mutableStateOf(AuthManager.signedIn) }
                var guided by remember { mutableStateOf(prefs.onboarded) }
                var connectAfterGuide by remember { mutableStateOf(false) }

                when {
                    locked -> LockScreen { locked = false }
                    !guided -> Guide { connect ->
                        prefs.setOnboarded()
                        connectAfterGuide = connect
                        guided = true
                    }
                    !signedIn -> SignInScreen(onSignedIn = { signedIn = true })
                    else -> {
                        val vm = model
                        if (connectAfterGuide) {
                            connectAfterGuide = false
                            vm.page = Page.CONNECT
                        }
                        pairLink?.let {
                            vm.pairLink = it
                            pairLink = null
                        }
                        if (openBackup) {
                            openBackup = false
                            vm.tab = 2
                            vm.transferSection = 3
                            vm.offerBackup = true
                        }
                        DriveCloudApp(vm)
                        if (shared.isNotEmpty()) {
                            val count = if (shared.size == 1) "1 file" else "${shared.size} files"
                            ConfirmDialog(
                                title = "Upload $count?",
                                text = "To “${vm.prefs.uploadFolder}” on ${vm.server.name}.",
                                confirm = "Upload",
                                onConfirm = {
                                    vm.upload(shared.toList(), source = "share")
                                    shared.clear()
                                    vm.tab = 2
                                    vm.transferSection = 2
                                },
                                onDismiss = { shared.clear() }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** Picks up files shared to the app, or a pairing link from a scanned code. */
    private fun take(intent: Intent) {
        @Suppress("DEPRECATION")
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE ->
                (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
            else -> emptyList()
        }
        // Only files handed over by other apps; never a path into our own storage
        val safe = uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
        if (safe.isNotEmpty()) {
            shared.clear()
            shared.addAll(safe)
        }
        if (intent.getBooleanExtra("offerBackup", false)) openBackup = true
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data?.scheme == "drivecloud" && data.host == "pair") {
            pairLink = data
        }
    }

    override fun onStop() {
        super.onStop()
        leftAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        LinkService.update(this)
        // A minute's grace, so picking a file to upload doesn't lock the app
        if (leftAt != 0L && AppPrefs(this).appLock && SystemClock.elapsedRealtime() - leftAt > 60_000) {
            locked = true
        }
    }
}
