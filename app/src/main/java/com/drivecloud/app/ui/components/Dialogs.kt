package com.drivecloud.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.drivecloud.app.ui.components.DcTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.SurfaceLow

/** A yes-or-no question. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val feel = rememberFeel()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceLow,
        title = { Text(title, color = Bright) },
        text = { Text(text, color = Muted) },
        confirmButton = {
            TextButton(onClick = {
                feel(Feel.HEAVY)
                onDismiss()
                onConfirm()
            }) { Text(confirm, color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )
}

/** Asks for the name of a new folder or a renamed file. */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceLow,
        title = { Text(title, color = Bright) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && name.trim() != initial,
                onClick = {
                    onDismiss()
                    onDone(name.trim())
                }
            ) { Text(confirm, color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )
}

/** Browses folders on the drive to choose where to move [moving]. */
@Composable
fun FolderPicker(vm: CloudViewModel, moving: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var folder by remember { mutableStateOf("") }
    val children by produceState<List<String>?>(null, folder) {
        value = null
        value = vm.load { it.list(folder) }.getOrNull()
            ?.filter { it.isDirectory && vm.join(folder, it.name) !in moving }
            ?.map { it.name }
            ?: emptyList()
    }
    val allowed = moving.none { it.substringBeforeLast('/', "") == folder }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceLow,
        title = { Text("Move to", color = Bright) },
        text = {
            Column {
                Text(
                    "Drive" + if (folder.isEmpty()) "" else " / ${folder.replace("/", " / ")}",
                    color = Accent,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LazyColumn(Modifier.height(260.dp)) {
                    if (folder.isNotEmpty()) {
                        item {
                            FolderLine("Back", Icons.AutoMirrored.Filled.ArrowBack) {
                                folder = folder.substringBeforeLast('/', "")
                            }
                        }
                    }
                    if (children == null) {
                        item { Text("Loading…", color = Muted, modifier = Modifier.padding(top = 12.dp)) }
                    }
                    items(children.orEmpty()) { name ->
                        FolderLine(name, Icons.Default.Folder) { folder = vm.join(folder, name) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = allowed,
                onClick = {
                    onDismiss()
                    onPick(folder)
                }
            ) { Text("Move here", color = if (allowed) Accent else Muted) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } }
    )
}

@Composable
private fun FolderLine(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Muted)
        Text(name, color = Bright, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
