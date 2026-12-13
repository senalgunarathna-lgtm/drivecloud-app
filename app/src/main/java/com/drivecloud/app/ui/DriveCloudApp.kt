package com.drivecloud.app.ui

import com.drivecloud.app.ui.screens.CleanerPage
import com.drivecloud.app.ui.screens.AlbumsPage
import androidx.compose.material.icons.filled.PhotoLibrary
import com.drivecloud.app.ui.screens.SafePage
import com.drivecloud.app.ui.components.DeleteAfterBackupEffect
import com.drivecloud.app.data.Online
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.drivecloud.app.ui.components.AppBackground
import com.drivecloud.app.ui.components.DockItem
import com.drivecloud.app.ui.components.FlyingIcon
import com.drivecloud.app.ui.components.FloatingDock
import com.drivecloud.app.ui.components.GlowBackground
import com.drivecloud.app.ui.components.LocalHapticLevel
import com.drivecloud.app.ui.components.LocalHaze
import com.drivecloud.app.ui.components.LocalMotion
import com.drivecloud.app.ui.components.LocalSharedScope
import com.drivecloud.app.ui.components.ToastBanner
import com.drivecloud.app.ui.components.TransferBar
import com.drivecloud.app.transfer.LinkService
import com.drivecloud.app.ui.components.Feel
import com.drivecloud.app.ui.components.rememberFeel
import com.drivecloud.app.ui.screens.ActivityPage
import com.drivecloud.app.ui.screens.BackupOffer
import com.drivecloud.app.ui.screens.ConnectPage
import com.drivecloud.app.ui.screens.FilesScreen
import com.drivecloud.app.ui.screens.MediaViewer
import com.drivecloud.app.ui.screens.PairLinkDialog
import com.drivecloud.app.ui.screens.SearchPage
import com.drivecloud.app.ui.screens.SettingsScreen
import com.drivecloud.app.ui.screens.StorageScreen
import com.drivecloud.app.ui.screens.TrashPage
import com.drivecloud.app.ui.screens.PdfReader
import com.drivecloud.app.ui.screens.SmartScreen
import com.drivecloud.app.ui.screens.TransfersScreen
import com.drivecloud.app.ui.screens.VideoPlayer

@Composable
fun DriveCloudApp(vm: CloudViewModel) {
    CompositionLocalProvider(
        LocalMotion provides vm.prefs.motion,
        LocalHapticLevel provides vm.prefs.haptics
    ) {
        DriveCloudScreen(vm)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun DriveCloudScreen(vm: CloudViewModel) {
    val tab = vm.tab

    // While the app is open: the live count, new versions, and the end of a watch pass
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        Online.checkForUpdate(context)
        Online.update?.let { vm.showToast("Version ${it.version} is ready. Open Settings to update.") }
        while (true) {
            Online.beat(context)
            delay(60_000)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            vm.endPassIfOver()
            delay(1_000)
        }
    }
    DeleteAfterBackupEffect()
    val feel = rememberFeel()
    val startCount = remember { vm.doneCount }

    LaunchedEffect(vm.doneCount) {
        if (vm.doneCount > startCount) feel(Feel.SUCCESS)
    }
    // Another buzz when something fails
    val failures = vm.transfers.count { it.failed }
    var seenFailures by remember { mutableStateOf(failures) }
    LaunchedEffect(failures) {
        if (failures > seenFailures) feel(Feel.ERROR)
        seenFailures = failures
    }

    // Transfers show their progress as a notification, which Android 13 asks about
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val busy = vm.transfers.any { it.active }
    val alerts = vm.prefs.connectAlerts && vm.server.token.isNotEmpty()
    LaunchedEffect(alerts) { LinkService.update(context) }
    LaunchedEffect(busy, alerts) {
        if ((busy || alerts) && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // While the app is on screen, keep an eye on the PC
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        var first = true
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!first) vm.onAppResumed()
            first = false
            vm.watchConnection()
        }
    }

    val dockItems = listOf(
        DockItem("Files", Icons.Default.Folder),
        DockItem("Photos", Icons.Default.PhotoLibrary),
        DockItem("Transfers", Icons.Default.SwapVert),
        DockItem("Storage", Icons.Default.DonutLarge),
        DockItem("Settings", Icons.Default.Settings)
    )

    // What the dock and transfer card blur
    val haze = remember { HazeState() }

    SharedTransitionLayout {
        CompositionLocalProvider(LocalSharedScope provides this, LocalHaze provides haze) {
            Box(Modifier.fillMaxSize().background(AppBackground)) {
                Box(Modifier.fillMaxSize().hazeSource(haze).background(AppBackground)) {
                GlowBackground()

                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val forward = targetState > initialState
                        (slideInHorizontally(spring(0.9f, 420f)) { if (forward) it / 12 else -it / 12 } +
                            scaleIn(spring(0.85f, 420f), initialScale = 0.97f) + fadeIn(tween(180, 40))) togetherWith
                            fadeOut(tween(90))
                    },
                    label = "tabs"
                ) { current ->
                    when (current) {
                        0 -> FilesScreen(vm)
                        1 -> if (vm.server.isPass) NotWithAPass() else SmartScreen(vm)
                        2 -> TransfersScreen(vm)
                        3 -> if (vm.server.isPass) NotWithAPass() else StorageScreen(vm)
                        else -> SettingsScreen(vm)
                    }
                }
                }

                // The Transfers tab already lists every transfer
                val barShown = tab != 2 && vm.transfers.any { !it.done }
                TransferBar(
                    vm,
                    visible = tab != 2,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 104.dp)
                )

                FlyingIcon(trigger = vm.doneCount - startCount)

                FloatingDock(
                    items = dockItems,
                    selected = tab,
                    onSelect = { vm.tab = it },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        // Stays above a folder that is growing or shrinking
                        .renderInSharedTransitionScopeOverlay(
                            renderInOverlay = { isTransitionActive && vm.viewer == null && vm.page == Page.NONE },
                            zIndexInOverlay = 1f
                        )
                )

                // Full-screen pages: search, trash, activity, connect. Kept while animating away.
                var shownPage by remember { mutableStateOf(vm.page) }
                LaunchedEffect(vm.page) { if (vm.page != Page.NONE) shownPage = vm.page }
                AnimatedVisibility(
                    visible = vm.page != Page.NONE,
                    enter = scaleIn(spring(0.82f, 420f), initialScale = 0.93f) + fadeIn(tween(170)),
                    exit = scaleOut(tween(160), targetScale = 0.95f) + fadeOut(tween(140))
                ) {
                    when (if (vm.page != Page.NONE) vm.page else shownPage) {
                        Page.SEARCH -> SearchPage(vm)
                        Page.TRASH -> TrashPage(vm)
                        Page.ACTIVITY -> ActivityPage(vm)
                        Page.CONNECT -> ConnectPage(vm)
                        Page.SAFE -> SafePage(vm)
                        Page.ALBUMS -> AlbumsPage(vm)
                        Page.CLEAN -> CleanerPage(vm)
                        Page.NONE -> {}
                    }
                }
                BackHandler(enabled = vm.page != Page.NONE) { vm.page = Page.NONE }

                // Kept while the viewer animates away
                var shownViewer by remember { mutableStateOf(vm.viewer) }
                LaunchedEffect(vm.viewer) { vm.viewer?.let { shownViewer = it } }
                AnimatedVisibility(
                    visible = vm.viewer != null,
                    enter = fadeIn(tween(220)),
                    exit = fadeOut(tween(260))
                ) {
                    (vm.viewer ?: shownViewer)?.let { state ->
                        MediaViewer(vm, state, this) { vm.viewer = null }
                    }
                }

                var shownVideo by remember { mutableStateOf(vm.video) }
                LaunchedEffect(vm.video) { vm.video?.let { shownVideo = it } }
                AnimatedVisibility(
                    visible = vm.video != null,
                    enter = fadeIn(tween(220)) + scaleIn(tween(260), initialScale = 0.92f),
                    exit = fadeOut(tween(200)) + scaleOut(tween(200), targetScale = 0.92f)
                ) {
                    (vm.video ?: shownVideo)?.let { path ->
                        VideoPlayer(vm, path) { vm.video = null }
                    }
                }

                var shownPdf by remember { mutableStateOf(vm.pdf) }
                LaunchedEffect(vm.pdf) { vm.pdf?.let { shownPdf = it } }
                AnimatedVisibility(
                    visible = vm.pdf != null,
                    enter = slideInVertically(tween(320)) { it / 5 } + fadeIn(tween(240)),
                    exit = slideOutVertically(tween(240)) { it / 5 } + fadeOut(tween(200))
                ) {
                    (vm.pdf ?: shownPdf)?.let { path ->
                        PdfReader(vm, path) { vm.pdf = null }
                    }
                }

                ToastBanner(
                    vm.toast,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (barShown) 224.dp else 118.dp)
                )

                PairLinkDialog(vm)
                BackupOffer(vm)
            }
        }
    }
}

/** A watch pass shows one drive or folder and nothing else. */
@Composable
private fun NotWithAPass() {
    androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.fillMaxSize(),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        androidx.compose.material3.Text("Not part of a watch pass", color = com.drivecloud.app.ui.theme.Muted)
    }
}
