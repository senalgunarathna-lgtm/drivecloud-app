package com.drivecloud.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import com.drivecloud.app.ui.components.DcFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.drivecloud.app.ui.components.DcTextButton as TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.SurfaceLow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Chooses the drive and folder that automatic backup copies into. */
@Composable
fun BackupLocationDialog(vm: CloudViewModel, onPick: (drive: String, folder: String) -> Unit, onDismiss: () -> Unit) {
    val server = vm.server
    var drive by remember { mutableStateOf(server.drive) }
    var folder by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun api() = CloudApi { server.copy(drive = drive) }

    val children by produceState<Result<List<String>>?>(null, drive, folder, version) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching { api().list(folder).filter { it.isDirectory }.map { it.name } }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceLow,
        title = { Text("Back up to", color = Bright) },
        text = {
            Column {
                if (server.drives.size > 1) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        server.drives.forEach {
                            FilterChip(
                                selected = it.id == drive,
                                onClick = {
                                    drive = it.id
                                    folder = ""
                                },
                                label = { Text(it.label) }
                            )
                        }
                    }
                }
                Text(
                    "Drive" + if (folder.isEmpty()) "" else " / ${folder.replace("/", " / ")}",
                    color = Accent,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LazyColumn(Modifier.height(250.dp)) {
                    if (folder.isNotEmpty()) {
                        item {
                            Line("Back", Icons.AutoMirrored.Filled.ArrowBack) {
                                folder = folder.substringBeforeLast('/', "")
                            }
                        }
                    }
                    item { Line("New folder here", Icons.Default.CreateNewFolder) { naming = true } }
                    val found = children
                    if (found == null) {
                        item { Text("Loading…", color = Muted, modifier = Modifier.padding(top = 12.dp)) }
                    } else if (found.isFailure) {
                        item { Text("Can't open this drive", color = Muted, modifier = Modifier.padding(top = 12.dp)) }
                    }
                    items(found?.getOrNull().orEmpty()) { name ->
                        Line(name, Icons.Default.Folder) { folder = vm.join(folder, name) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = children?.isSuccess == true,
                onClick = {
                    onDismiss()
                    onPick(drive, folder)
                }
            ) { Text("Use this folder", color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )

    if (naming) {
        NameDialog(
            "New folder", "", "Create",
            onDone = { name ->
                scope.launch {
                    val made = withContext(Dispatchers.IO) { runCatching { api().newFolder(folder, name) } }
                    made.onSuccess { folder = vm.join(folder, name) }
                        .onFailure { vm.showToast(it.message ?: "Couldn't create the folder") }
                    version++
                }
            },
            onDismiss = { naming = false }
        )
    }
}

@Composable
private fun Line(name: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Muted)
        Text(name, color = Bright, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
