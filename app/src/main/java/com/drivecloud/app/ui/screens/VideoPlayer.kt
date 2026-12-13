package com.drivecloud.app.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.drivecloud.app.ui.CloudViewModel
import kotlinx.coroutines.delay

/** Plays a video straight from the drive, and carries on where you stopped last time. */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(vm: CloudViewModel, path: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val positions = remember { context.getSharedPreferences("drivecloud_positions", Context.MODE_PRIVATE) }
    val key = remember(path) { vm.imageKey("video", path) }
    var error by remember(path) { mutableStateOf<String?>(null) }

    val player = remember(path) {
        val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(vm.mediaHeaders())
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(context, http))
            )
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(vm.mediaUrl(path)))
                seekTo(positions.getLong(key, 0))
                prepare()
                playWhenReady = true
            }
    }

    fun remember() {
        val position = player.currentPosition
        val length = player.duration
        val editor = positions.edit()
        // Near the start or the end there is nothing worth resuming
        if (position < 5_000 || (length > 0 && position > length - 10_000)) editor.remove(key)
        else editor.putLong(key, position)
        editor.apply()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error = "This phone can't play it (${e.errorCodeName}). Try downloading it."
            }
        }
        player.addListener(listener)
        onDispose {
            remember()
            player.release()
        }
    }

    // Stop the sound when the app goes to the background
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
                remember()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(5_000)
            if (player.isPlaying) remember()
        }
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    BackHandler(onBack = onClose)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        AndroidView(
            factory = { PlayerView(it).apply { setShowNextButton(false); setShowPreviousButton(false) } },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
        )
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
            }
            Text(
                path.substringAfterLast('/'),
                color = Color.White,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!vm.server.isPass) {
                IconButton(onClick = {
                    vm.download(path)
                    vm.showToast("Downloading")
                }) {
                    Icon(Icons.Default.Download, contentDescription = "Download", tint = Color.White)
                }
            }
        }
        error?.let {
            Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(32.dp))
        }
    }
}
