package com.drivecloud.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.Duplicates
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Panel2

/** Favorites, the albums, and what review clients picked. */
@Composable
fun AlbumsPage(vm: CloudViewModel) {
    var open by remember { mutableStateOf<Pair<String, String>?>(null) }  // kind to name
    var deleting by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.loadLibrary() }
    val current = open
    BackHandler(enabled = current != null) { open = null }

    if (current != null) {
        val (kind, name) = current
        val files = when (kind) {
            "album" -> vm.albums.albums[name].orEmpty()
            "picks" -> vm.albums.picks[name].orEmpty()
            else -> vm.favorites.toList()
        }
        PageFrame(name, onBack = { open = null }) {
            FileGrid(vm, files, onHold = { path ->
                when (kind) {
                    "album" -> vm.changeLibrary("Removed from $name", "album_remove", listOf(path), name)
                    "favorites" -> vm.toggleFavorite(path)
                }
            })
        }
        return
    }

    PageFrame("Albums", onBack = { vm.page = Page.NONE }) {
        val albums = vm.albums.albums.entries.sortedBy { it.key.lowercase() }
        val picks = vm.albums.picks.entries.filter { it.value.isNotEmpty() }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
            item {
                InfoRow(Icons.Default.Favorite, "Favorites", "${vm.favorites.size} files",
                    onClick = { open = "favorites" to "Favorites" })
            }
            items(albums, key = { "a-" + it.key }) { (name, files) ->
                InfoRow(Icons.Default.Collections, name, "${files.size} files", onClick = { open = "album" to name }) {
                    IconButton(onClick = { deleting = name }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete album", tint = Muted)
                    }
                }
            }
            items(picks, key = { "p-" + it.key }) { (client, files) ->
                InfoRow(Icons.Default.ThumbUp, "Picked by $client", "${files.size} files",
                    onClick = { open = "picks" to client })
            }
            if (albums.isEmpty()) {
                item {
                    Text(
                        "To make an album, hold a file in Files to select it, then press “Add to album”.",
                        color = Muted, fontSize = 13.sp
                    )
                }
            }
        }
    }

    deleting?.let { name ->
        ConfirmDialog(
            title = "Delete this album?",
            text = "“$name” is removed from your albums. The files stay on the drive.",
            confirm = "Delete album",
            onConfirm = { vm.changeLibrary("Album deleted", "album_delete", name = name) },
            onDismiss = { deleting = null }
        )
    }
}

/** Pictures of the files at [paths]. Holding one removes it from where it is listed. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGrid(vm: CloudViewModel, paths: List<String>, onHold: (String) -> Unit) {
    val feel = rememberFeel()
    if (paths.isEmpty()) {
        Text("Nothing here yet.", color = Muted)
        return
    }
    val pictures = paths.filter { isImage(it) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 30.dp)
    ) {
        items(paths, key = { it }) { path ->
            val name = path.substringAfterLast('/')
            val picture = if (isImage(name) || isVideoFile(name)) {
                rememberRemoteImage(key = vm.imageKey("thumb", path), sample = vm.prefs.thumbQuality.sample) {
                    vm.thumbAt(path)
                }
            } else null
            Box(
                Modifier
                    .animateItem()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Panel2)
                    .combinedClickable(onClick = {
                        feel(Feel.CLICK)
                        when {
                            isImage(name) -> vm.viewer = ViewerState(
                                pictures.map { Photo(it.substringAfterLast('/'), it) },
                                pictures.indexOf(path).coerceAtLeast(0)
                            )
                            isVideoFile(name) -> vm.video = path
                            isPdf(name) -> vm.pdf = path
                            else -> vm.download(path)
                        }
                    }, onLongClick = {
                        feel(Feel.HEAVY)
                        onHold(path)
                    }),
                contentAlignment = Alignment.Center
            ) {
                if (picture != null) Image(picture, name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(name, color = Bright, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(6.dp))
                if (isVideoFile(name)) Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White)
            }
        }
    }
}

/** Files that are on the drive more than once, and the space the extra copies take. */
@Composable
fun CleanerPage(vm: CloudViewModel) {
    var found by remember { mutableStateOf<Duplicates?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<List<String>?>(null) }
    val feel = rememberFeel()

    LaunchedEffect(round) {
        found = null
        failed = null
        vm.load { it.duplicates() }
            .onSuccess {
                found = it
                feel(Feel.SUCCESS)
            }
            .onFailure { failed = it.message ?: "Can't reach your PC" }
    }

    PageFrame("Clean up", onBack = { vm.page = Page.NONE }) {
        val result = found
        when {
            failed != null -> Text(failed.orEmpty(), color = Muted)
            result == null -> LoadingPattern("Comparing your files…")
            result.groups.isEmpty() -> Text("No duplicate files found. Your drive is tidy.", color = Muted)
            else -> {
                Text("${formatSize(result.wasted)} is taken by extra copies", color = Bright, fontWeight = FontWeight.SemiBold)
                Text(
                    "The oldest copy of each is kept. Removed copies go to the trash, so you can put them back." +
                        if (result.partial) " The drive is large, so this is not everything." else "",
                    color = Muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                DcButton(onClick = { removing = result.groups.flatMap { it.paths.drop(1) } }) {
                    Text("Remove all extra copies")
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
                    items(result.groups, key = { it.paths.first() }) { group ->
                        InfoRow(
                            Icons.Default.ContentCopy,
                            group.paths.first().substringAfterLast('/'),
                            "${group.paths.size} copies · ${formatSize(group.size)} each\n" +
                                group.paths.joinToString("\n") { it.substringBeforeLast('/', "Drive") }
                        ) {
                            DcTextButton(onClick = { removing = group.paths.drop(1) }) { Text("Remove") }
                        }
                    }
                }
            }
        }
    }

    removing?.let { paths ->
        ConfirmDialog(
            title = "Remove ${paths.size} extra ${if (paths.size == 1) "copy" else "copies"}?",
            text = "They go to the trash on the drive. One copy of each file stays where it is.",
            confirm = "Move to trash",
            onConfirm = {
                vm.delete(paths)
                found = found?.let { old ->
                    val groups = old.groups.filterNot { group -> group.paths.drop(1).all { it in paths } }
                    old.copy(groups = groups, wasted = groups.sumOf { it.size * (it.paths.size - 1) })
                }
            },
            onDismiss = { removing = null }
        )
    }
}
