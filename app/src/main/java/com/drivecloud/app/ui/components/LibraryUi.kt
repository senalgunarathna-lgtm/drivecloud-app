package com.drivecloud.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Creator
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.SurfaceLow

/** Puts files into an existing album, or a new one. */
@Composable
fun AlbumPicker(vm: CloudViewModel, paths: List<String>, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    fun add(album: String) {
        vm.changeLibrary("Added to $album", "album_add", paths, album)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to album", color = Bright) },
        text = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                vm.albums.albums.keys.sorted().forEach { album ->
                    Text(
                        album,
                        color = Bright,
                        modifier = Modifier.fillMaxWidth().clickable { add(album) }.padding(vertical = 12.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("New album") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { DcTextButton(onClick = { add(name.trim()) }, enabled = name.isNotBlank()) { Text("Create") } },
        dismissButton = { DcTextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )
}

/** Creator mode: moves the photos and videos in a folder into one folder per day. */
@Composable
fun SortByDateDialog(vm: CloudViewModel, folder: String, onDismiss: () -> Unit) {
    var project by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sort by date?", color = Bright) },
        text = {
            Column {
                Text(
                    "Photos and videos lying directly in “${folder.ifEmpty { "this drive" }}” are moved into one " +
                        "folder for each day they were taken. Nothing is deleted or overwritten.",
                    color = Muted,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = project,
                    onValueChange = { project = it.take(60) },
                    label = { Text("Project name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            DcTextButton(onClick = {
                vm.sortByDate(folder, project.trim())
                onDismiss()
            }) { Text("Sort") }
        },
        dismissButton = { DcTextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )
}

/** In the full-screen viewer: favorite (or a client's pick), and camera details in Creator mode. */
@Composable
fun ViewerActions(vm: CloudViewModel, path: String) {
    val feel = rememberFeel()
    var details by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var asked by remember { mutableStateOf<String?>(null) }
    // Files in the Safe are not listed anywhere, so they can't be favorites
    val private = path.startsWith("safe:")

    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!private) {
            val marked = if (vm.server.isPass) path in vm.myPicks else path in vm.favorites
            if (vm.server.isPass || vm.server.canWrite) {
                IconButton(onClick = {
                    feel(if (marked) Feel.SWITCH_OFF else Feel.SWITCH_ON)
                    if (vm.server.isPass) vm.togglePick(path) else vm.toggleFavorite(path)
                }) {
                    Icon(
                        if (marked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (vm.server.isPass) "Pick" else "Favorite",
                        tint = if (marked) Accent else Color.White
                    )
                }
            }
            if (Creator.on && vm.server.canWrite) {
                IconButton(onClick = { asked = path }) {
                    Icon(Icons.Default.Info, contentDescription = "Details", tint = Color.White)
                }
            }
        }
    }

    asked?.let { file ->
        LaunchedEffect(file) {
            details = null
            details = vm.load { api: CloudApi -> api.details(file) }.getOrDefault(emptyList())
        }
        AlertDialog(
            onDismissRequest = { asked = null },
            containerColor = SurfaceLow,
            title = { Text(file.substringAfterLast('/'), color = Bright, fontSize = 16.sp) },
            text = {
                Column {
                    val rows = details
                    if (rows == null) Text("Reading…", color = Muted)
                    else if (rows.isEmpty()) Text("No details for this file", color = Muted)
                    else rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(label, color = Muted, modifier = Modifier.weight(1f))
                            Text(value, color = Bright)
                        }
                    }
                }
            },
            confirmButton = { DcTextButton(onClick = { asked = null }) { Text("Close") } }
        )
    }
}
