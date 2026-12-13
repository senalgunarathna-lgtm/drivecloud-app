package com.drivecloud.app.ui.screens

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import com.drivecloud.app.ui.components.DcFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.Found
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Panel2
import kotlinx.coroutines.delay

private val kinds = listOf(
    "" to "Everything", "photos" to "Photos", "videos" to "Videos", "pdfs" to "PDFs",
    "documents" to "Documents", "audio" to "Music", "folders" to "Folders"
)

private enum class Order(val label: String) { MATCH("Best match"), NEWEST("Newest"), LARGEST("Largest") }

private val ideas = listOf("dog", "food", "beach", "car", "screenshot 2026", "pdf")

/** The matched words in [text] are picked out in the accent color. */
private fun highlight(text: String, words: List<String>): AnnotatedString = buildAnnotatedString {
    append(text)
    val lower = text.lowercase()
    words.filter { it.isNotEmpty() }.forEach { word ->
        var at = lower.indexOf(word)
        while (at >= 0) {
            addStyle(SpanStyle(color = Accent, fontWeight = FontWeight.Bold), at, at + word.length)
            at = lower.indexOf(word, at + word.length)
        }
    }
}

/** Searches every file on the drive by any words in its name, folders, type or date. */
@Composable
fun SearchPage(vm: CloudViewModel) {
    val context = LocalContext.current
    val store = remember { context.getSharedPreferences("drivecloud_search", Context.MODE_PRIVATE) }
    var recent by remember {
        mutableStateOf(store.getString("recent", "").orEmpty().split("\n").filter { it.isNotBlank() })
    }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("") }
    var order by remember { mutableStateOf(Order.MATCH) }
    var results by remember { mutableStateOf<List<Found>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    val feel = rememberFeel()
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun keep() {
        val text = query.trim()
        if (text.isEmpty()) return
        recent = (listOf(text) + recent.filter { !it.equals(text, true) }).take(8)
        store.edit().putString("recent", recent.joinToString("\n")).apply()
    }

    LaunchedEffect(query, kind) {
        val text = query.trim()
        if (text.isEmpty() && kind.isEmpty()) {
            results = emptyList()
            total = 0
            note = ""
            busy = false
            return@LaunchedEffect
        }
        delay(350)  // wait for typing to pause
        busy = true
        val (found, offline) = vm.search(text, kind)
        results = found.results
        total = found.total
        busy = false
        note = when {
            offline -> "PC offline: searching folders you have opened before"
            found.partial -> "Very large drive: not every file has been looked at"
            else -> ""
        }
    }

    val words = query.trim().lowercase().split(Regex("\\s+"))
    val shown = remember(results, order) {
        when (order) {
            Order.MATCH -> results
            Order.NEWEST -> results.sortedByDescending { it.entry.modified }
            Order.LARGEST -> results.sortedByDescending { it.entry.size }
        }
    }

    PageFrame("Search", onBack = { vm.page = Page.NONE }) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Names, or what is in a photo…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keep()
                keyboard.clearFocus()
            }),
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().focusRequester(focus)
        )

        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            kinds.forEach { (value, label) ->
                FilterChip(
                    selected = kind == value,
                    onClick = {
                        feel(Feel.TICK)
                        kind = value
                    },
                    label = { Text(label) }
                )
            }
        }

        if (results.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (total > results.size) "$total found, showing ${results.size}" else "$total found",
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Order.entries.forEach {
                    Text(
                        it.label,
                        color = if (order == it) Accent else Muted,
                        fontSize = 12.sp,
                        fontWeight = if (order == it) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .clickable {
                                feel(Feel.TICK)
                                order = it
                            }
                            .padding(horizontal = 7.dp, vertical = 10.dp)
                    )
                }
            }
        }
        if (note.isNotEmpty()) Text(note, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))

        val idle = query.isBlank() && kind.isEmpty()
        LazyColumn(
            modifier = Modifier.fillMaxSize().fadingEdges(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp)
        ) {
            when {
                idle -> {
                    item {
                        Text(
                            "Type what is in a photo, such as “dog” or “beach”, or words from a name, folder or date.",
                            color = Muted,
                            fontSize = 13.sp
                        )
                    }
                    item { Chips("Try", ideas) { query = it } }
                    if (recent.isNotEmpty()) {
                        item { Text("Recent searches", color = Bright, fontWeight = FontWeight.SemiBold) }
                        items(recent) { past ->
                            InfoRow(Icons.Default.History, past, "Search again", onClick = { query = past })
                        }
                    }
                }
                busy && shown.isEmpty() -> item { SkeletonList(5) }
                !busy && shown.isEmpty() -> item { Text("Nothing matches all of those words.", color = Muted) }
                else -> items(shown, key = { it.path }) { found ->
                    ResultRow(vm, found, words, Modifier.animateItem()) {
                        keep()
                        feel(Feel.CLICK)
                        val entry = found.entry
                        when {
                            entry.isDirectory -> vm.openPath(found.path)
                            isImage(entry.name) -> {
                                val photos = shown.filter { isImage(it.entry.name) && !it.entry.isDirectory }
                                vm.viewer = ViewerState(
                                    photos.map { Photo(it.entry.name, it.path) },
                                    photos.indexOf(found).coerceAtLeast(0)
                                )
                            }
                            isVideoFile(entry.name) -> vm.video = found.path
                            isPdf(entry.name) -> vm.pdf = found.path
                            else -> vm.openPath(found.path.substringBeforeLast('/', ""))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(title: String, values: List<String>, onPick: (String) -> Unit) {
    Column(Modifier.animateContentSize()) {
        Text(title, color = Bright, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            values.forEach { FilterChip(selected = false, onClick = { onPick(it) }, label = { Text(it) }) }
        }
    }
}

@Composable
private fun ResultRow(vm: CloudViewModel, found: Found, words: List<String>, modifier: Modifier, onClick: () -> Unit) {
    val entry = found.entry
    val media = !entry.isDirectory && (isImage(entry.name) || isVideoFile(entry.name))
    val picture = if (media) {
        rememberRemoteImage(key = vm.imageKey("thumb", found.path), sample = vm.prefs.thumbQuality.sample) {
            vm.thumbAt(found.path)
        }
    } else {
        null
    }
    val folder = found.path.substringBeforeLast('/', "").ifEmpty { "Drive" }

    Row(
        modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Panel2),
            contentAlignment = Alignment.Center
        ) {
            if (picture != null) {
                Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(
                    when {
                        entry.isDirectory -> Icons.Default.Folder
                        isVideoFile(entry.name) -> Icons.Default.Movie
                        isPdf(entry.name) -> Icons.Default.PictureAsPdf
                        entry.name.substringAfterLast('.').lowercase() in setOf("mp3", "wav", "flac", "m4a", "ogg") ->
                            Icons.Default.MusicNote
                        else -> Icons.AutoMirrored.Filled.InsertDriveFile
                    },
                    contentDescription = null,
                    tint = if (entry.isDirectory) Accent else Muted
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(highlight(entry.name, words), color = Bright, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                highlight(folder, words),
                color = Muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                (if (entry.isDirectory) "Folder" else formatSize(entry.size)) + " · " + formatDate(entry.modified),
                color = Muted,
                fontSize = 11.sp
            )
        }
        if (!entry.isDirectory) {
            IconButton(onClick = {
                vm.download(found.path)
                vm.showToast("Downloading ${entry.name}")
            }) {
                Icon(Icons.Default.Download, contentDescription = "Download", tint = Muted)
            }
        }
    }
}
