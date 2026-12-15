@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.drivecloud.app.ui.screens

import com.drivecloud.app.ui.Creator
import androidx.compose.material.icons.filled.Lock
import kotlinx.coroutines.delay
import android.text.format.DateUtils
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import com.drivecloud.app.ui.components.DcButton as Button
import androidx.compose.material3.ButtonDefaults
import com.drivecloud.app.ui.components.DcFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.R
import com.drivecloud.app.data.Entry
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Transfer
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.SortMode
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Line
import com.drivecloud.app.ui.theme.Look
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.drivecloud.app.ui.theme.Panel
import com.drivecloud.app.ui.theme.Panel2
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun FilesScreen(vm: CloudViewModel) {
    var sheetPath by remember { mutableStateOf<Pair<Entry, String>?>(null) }
    var showRecent by remember { mutableStateOf(false) }
    val filter = vm.filesFilter
    val scrollStates = remember(vm.server.id, vm.server.drive) { mutableMapOf<String, LazyListState>() }
    val crumbs = vm.crumbs()

    // Back gesture: the folder page shrinks under your finger, then closes
    val scope = rememberCoroutineScope()
    var back by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = vm.path.isNotEmpty() || vm.selected.isNotEmpty()) { events ->
        try {
            events.collect { if (vm.selected.isEmpty()) back = it.progress }
            if (vm.selected.isNotEmpty()) vm.clearSelection() else vm.goUp()
            back = 0f
        } catch (e: CancellationException) {
            scope.launch { animate(back, 0f) { value, _ -> back = value } }
            throw e
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Header(vm)
            Switcher(vm)
            Spacer(Modifier.height(10.dp))

            // The folder path only shows once you are inside a folder
            if (crumbs.isNotEmpty()) {
                PathChips(crumbs) { vm.jumpTo(it) }
                Spacer(Modifier.height(8.dp))
            }

            PillTabs(
                labels = listOf("All", "Photos", "Videos", "PDFs"),
                selected = filter,
                onSelect = { vm.filesFilter = it }
            )

            // Only shows when something is selected, or files are waiting to be pasted
            if (vm.selected.isNotEmpty() || (vm.clipboard.isNotEmpty() && vm.server.canWrite) || Creator.on) {
                Spacer(Modifier.height(8.dp))
                ActionRow(vm, showRecent) { showRecent = !showRecent }
            }

            Spacer(Modifier.height(4.dp))

            // The item count, and the switch to recent files, on one quiet line
            val tap = rememberFeel()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!showRecent && filter == 0) {
                    CountUpText(
                        target = vm.entries.size.toLong(),
                        format = { "$it items" },
                        color = Muted,
                        sizeSp = 13
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (showRecent) "All files" else "Recent",
                    color = Bright,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            tap(Feel.CLICK)
                            showRecent = !showRecent
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            StatusCard(vm)

            Spacer(Modifier.height(10.dp))

            // Pull down to refresh
            var pulled by remember { mutableStateOf(false) }
            LaunchedEffect(vm.loading) { if (!vm.loading) pulled = false }
            val pullState = rememberPullToRefreshState()
            val refreshing = pulled && vm.loading
            val feel = rememberFeel()
            val ready = pullState.distanceFraction >= 1f
            LaunchedEffect(ready) { if (ready && !refreshing) feel(Feel.HOLD) }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    pulled = true
                    vm.refresh()
                },
                state = pullState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                indicator = {
                    PullShape(pullState, refreshing, Modifier.align(Alignment.TopCenter))
                }
            ) {
                AnimatedContent(
                    targetState = vm.path to showRecent,
                    transitionSpec = {
                        // The folder card does the moving; the rest of the page only fades
                        (fadeIn(tween(260, delayMillis = 60)) + scaleIn(tween(320), initialScale = 0.96f))
                            .togetherWith(fadeOut(tween(160)))
                    },
                    modifier = Modifier.graphicsLayer {
                        val shrink = 1f - 0.1f * back
                        scaleX = shrink
                        scaleY = shrink
                        translationX = 24.dp.toPx() * back
                    },
                    label = "folder"
                ) { state ->
                    if (state.second) {
                        RecentList(vm)
                    } else {
                        Box(Modifier.fillMaxSize().folderContainer(state.first, this@AnimatedContent)) {
                            FolderList(
                                vm = vm,
                                dir = state.first,
                                filter = filter,
                                scrollState = scrollStates.getOrPut(state.first) { LazyListState() },
                                visibility = this@AnimatedContent,
                                onSheet = { entry, path -> sheetPath = entry to path }
                            )
                        }
                    }
                }
            }
        }

        if (vm.server.canWrite) {
            var naming by remember { mutableStateOf(false) }
            UploadFab(
                raised = vm.transfers.any { !it.done },
                onUpload = { vm.upload(it) },
                onNewFolder = { naming = true }
            )
            if (naming) {
                NameDialog("New folder", "", "Create", onDone = { vm.newFolder(it) }, onDismiss = { naming = false })
            }
        }
    }

    sheetPath?.let { (entry, path) ->
        DownloadSheet(
            entry = entry,
            defaultDest = vm.prefs.downloadDest,
            onDismiss = { sheetPath = null },
            onConfirm = { dest ->
                vm.download(path, dest)
                sheetPath = null
            }
        )
    }
}

/** Where you are, as tappable folder chips. New levels slide in and the row follows them. */
@Composable
private fun PathChips(crumbs: List<String>, onJump: (Int) -> Unit) {
    val scroll = rememberScrollState()
    val feel = rememberFeel()
    LaunchedEffect(crumbs.size, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(20.dp))
            .horizontalScroll(scroll)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        (listOf("Drive") + crumbs).forEachIndexed { level, name ->
            if (level > 0) {
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Muted, modifier = Modifier.size(16.dp))
            }
            val here = level == crumbs.size
            var shown by remember(name, level) { mutableStateOf(false) }
            LaunchedEffect(name, level) { shown = true }
            AnimatedVisibility(
                visible = shown,
                enter = fadeIn(tween(motionMs(220))) + slideInHorizontally(tween(motionMs(260))) { it / 2 }
            ) {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(if (here) Accent else Look.colors.tile)
                        .clickable {
                            feel(Feel.TICK)
                            onJump(level)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (level == 0) Icons.Default.Storage else Icons.Default.Folder,
                        contentDescription = null,
                        tint = if (here) OnAccent else Muted,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        name,
                        color = if (here) OnAccent else Bright,
                        fontSize = 13.sp,
                        fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(vm: CloudViewModel) {
    val feel = rememberFeel()
    Row(verticalAlignment = Alignment.CenterVertically) {
        LogoMark(size = 46.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Drive Cloud",
                style = MaterialTheme.typography.headlineMedium,
                fontSize = 21.sp,
                color = Bright,
                maxLines = 1,
                softWrap = false
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                PulseDot(active = vm.online)
                Spacer(Modifier.width(8.dp))
                Text(
                    (if (vm.online) "Online" else "Offline") + " · ${vm.server.name}" +
                        when {
                            vm.server.isPass -> " · " + timeLeft(vm.server.expiresAt)
                            vm.server.canWrite -> ""
                            else -> " · read-only"
                        },
                    color = Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (vm.server.canWrite) {
            BarButton(Icons.Default.Lock, "Safe") {
                feel(Feel.CLICK)
                vm.page = Page.SAFE
            }
            Spacer(Modifier.width(5.dp))
        }
        BarButton(Icons.Default.Search, "Search") {
            feel(Feel.CLICK)
            vm.page = Page.SEARCH
        }
        Spacer(Modifier.width(5.dp))

        // Rolls once when pressed, and keeps rolling while the folder is still loading
        val spin = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        val turn = motionMs(650)
        BarButton(Icons.Default.Refresh, "Refresh", rotation = { spin.value }) {
            feel(Feel.CLICK)
            vm.refresh()
            if (!spin.isRunning) {
                scope.launch {
                    do {
                        spin.snapTo(0f)
                        spin.animateTo(360f, tween(turn, easing = FastOutSlowInEasing))
                    } while (vm.loading && turn > 0)
                    spin.snapTo(0f)
                }
            }
        }
    }
}

/** How long a watch pass has left, counting down each second. */
@Composable
private fun timeLeft(endsAt: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endsAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val seconds = ((endsAt - now) / 1000).coerceAtLeast(0)
    val hours = seconds / 3600
    val rest = "%d:%02d".format(seconds % 3600 / 60, seconds % 60)
    return if (hours > 0) "$hours h ${seconds % 3600 / 60} min left" else "$rest left"
}

/** A round button dressed like the dock, which squeezes when pressed. */
@Composable
private fun BarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    rotation: () -> Float = { 0f },
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressFeedback(source)
            .size(42.dp)
            .barStyle(CircleShape)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = Bright,
            modifier = Modifier.size(21.dp).graphicsLayer { rotationZ = rotation() }
        )
    }
}

/** Chips for changing PC or drive, shown only when there is a choice. */
@Composable
private fun Switcher(vm: CloudViewModel) {
    val servers = Servers.all
    val drives = vm.server.drives
    if (servers.size < 2 && drives.size < 2) return
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (servers.size > 1) {
            servers.forEach {
                FilterChip(
                    selected = it.id == vm.server.id,
                    onClick = { vm.switchServer(it.id) },
                    label = { Text(it.name) }
                )
            }
        }
        if (drives.size > 1) {
            drives.forEach {
                FilterChip(
                    selected = it.id == vm.server.drive,
                    onClick = { vm.switchDrive(it.id) },
                    label = { Text(it.label) }
                )
            }
        }
    }
}

/** "Recent", or what can be done with the selected files. */
@Composable
private fun ActionRow(vm: CloudViewModel, showRecent: Boolean, onRecent: () -> Unit) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var moving by remember { mutableStateOf<List<String>?>(null) }
    var deleting by remember { mutableStateOf<List<String>?>(null) }
    var filing by remember { mutableStateOf<List<String>?>(null) }
    var sorting by remember { mutableStateOf(false) }
    val selected = vm.selected.toList()
    val feel = rememberFeel()

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        @Composable
        fun chip(label: String, chosen: Boolean = false, onClick: () -> Unit) =
            FilterChip(
                selected = chosen,
                onClick = {
                    feel(Feel.CLICK)
                    onClick()
                },
                label = { Text(label) }
            )

        if (selected.isEmpty()) {
            if (vm.clipboard.isNotEmpty() && vm.server.canWrite) {
                chip("Paste ${vm.clipboard.size} here", true) { vm.paste() }
                chip("Cancel paste") { vm.clearClipboard() }
            }
            if (Creator.on && vm.server.canWrite) chip("Sort by date") { sorting = true }
        } else {
            chip("Download ${selected.size}", true) { vm.downloadSelected() }
            if (vm.server.canWrite) {
                chip("Favorite") { vm.changeLibrary("Added to favorites", "favorite", selected) }
                chip("Add to album") { filing = selected }
            }
            if (vm.server.canWrite) {
                chip("Copy") { vm.copyToClipboard(selected, cut = false) }
                chip("Cut") { vm.copyToClipboard(selected, cut = true) }
                chip("To Safe") { vm.moveToSafe(selected) }
                if (selected.size == 1) chip("Rename") { renaming = selected.first() }
                chip("Move") { moving = selected }
                chip("Delete") { deleting = selected }
            }
            chip("Clear") { vm.clearSelection() }
        }
    }

    filing?.let { paths -> AlbumPicker(vm, paths) { filing = null } }
    if (sorting) SortByDateDialog(vm, vm.path) { sorting = false }

    renaming?.let { path ->
        NameDialog(
            "Rename",
            path.substringAfterLast('/'),
            "Rename",
            onDone = { vm.rename(path, it) },
            onDismiss = { renaming = null }
        )
    }
    moving?.let { paths ->
        FolderPicker(vm, paths, onPick = { vm.move(paths, it) }, onDismiss = { moving = null })
    }
    deleting?.let { paths ->
        val what = if (paths.size == 1) "“${paths.first().substringAfterLast('/')}”" else "${paths.size} items"
        ConfirmDialog(
            title = "Move to trash?",
            text = "$what will go to the trash on the drive. You can put it back from the Storage tab.",
            confirm = "Move to trash",
            onConfirm = { vm.delete(paths) },
            onDismiss = { deleting = null }
        )
    }
}

/** Explains why the PC can't be reached, or how old the list on screen is. */
@Composable
private fun StatusCard(vm: CloudViewModel) {
    AnimatedVisibility(
        visible = vm.needsPairing || (!vm.online && vm.errorMessage != null),
        enter = fadeIn(tween(200)) + expandVertically(),
        exit = fadeOut(tween(150)) + shrinkVertically()
    ) {
        Column(
            Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .glass(RoundedCornerShape(20.dp))
                .padding(14.dp)
        ) {
            val seen = vm.lastSeen
            when {
                vm.needsPairing || vm.server.url.isEmpty() -> SetupGuide { vm.page = Page.CONNECT }
                seen != null -> {
                    Text("Offline", color = Bright, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Showing the list from " + DateUtils.getRelativeTimeSpanString(seen).toString() +
                            ". Uploads wait until your PC is back.",
                        color = Muted,
                        fontSize = 13.sp
                    )
                }
                else -> {
                    Text("Can't reach your PC", color = Bright, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Check that Tailscale is on, the Drive Cloud app is running on your PC, " +
                            "and the drive is connected.",
                        color = Muted,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

/** The pull-to-refresh mark: a shape that stretches and changes as you pull, then keeps morphing. */
@Composable
private fun PullShape(state: PullToRefreshState, refreshing: Boolean, modifier: Modifier) {
    val pulled = if (refreshing) 1f else state.distanceFraction
    if (pulled <= 0f) return
    Box(
        modifier
            .graphicsLayer {
                translationY = (pulled.coerceAtMost(1.5f) * 56.dp.toPx()) - 44.dp.toPx()
                alpha = pulled.coerceIn(0f, 1f)
                val s = 0.6f + 0.4f * pulled.coerceIn(0f, 1f)
                scaleX = s
                scaleY = s * (1f + (pulled - 1f).coerceIn(0f, 0.5f) * 0.5f)
            }
            .size(46.dp)
            .clip(CircleShape)
            .background(Panel2),
        contentAlignment = Alignment.Center
    ) {
        if (refreshing) {
            MorphingLoader(size = 28.dp)
        } else {
            Canvas(Modifier.size(28.dp)) { drawMorph(pulled * 2.5f, Accent) }
        }
    }
}

@Composable
private fun FolderList(
    vm: CloudViewModel,
    dir: String,
    filter: Int,
    scrollState: LazyListState,
    visibility: AnimatedVisibilityScope,
    onSheet: (Entry, String) -> Unit
) {
    val feel = rememberFeel()
    fun pathIn(entry: Entry) = vm.join(dir, entry.name)

    val all = vm.listing[dir]
    val favKey = vm.favorites.toList()

    // The Photos, Videos and PDFs tabs look through this folder and everything inside it
    val media = vm.media
    LaunchedEffect(filter, vm.loading) { if (filter != 0 && !vm.loading) vm.loadMedia() }

    val shown = remember(all, media, vm.prefs.sortMode, vm.prefs.sortDesc, favKey, filter, dir) {
        val here = all.orEmpty().map { it to pathIn(it) }
        val files = if (filter == 0) {
            here
        } else {
            val deeper = when (filter) {
                1 -> media?.images
                2 -> media?.videos
                else -> media?.pdfs
            }.orEmpty()
                .filter { dir.isEmpty() || it.path.startsWith("$dir/") }
                .map { Entry(it.path.substringAfterLast('/'), false, it.size, it.modified) to it.path }
            (here.filter { !it.first.isDirectory && matchesFilter(it.first.name, filter) } + deeper)
                .distinctBy { it.second }
        }
        sortEntries(files, vm.prefs.sortMode, vm.prefs.sortDesc) { it in favKey }
    }
    val images = remember(shown) { shown.filter { !it.first.isDirectory && isImage(it.first.name) } }
    val rows = remember(shown, filter) {
        val folders = shown.filter { it.first.isDirectory }
        val files = shown.filter { !it.first.isDirectory }
        val title = listOf("Files", "Photos", "Videos", "PDFs")[filter]
        buildList<ListRow> {
            if (folders.isNotEmpty()) add(ListRow.Header("Folders", folders.size))
            folders.forEach { add(ListRow.Item(it.first, it.second)) }
            if (files.isNotEmpty()) add(ListRow.Header(title, files.size))
            files.forEach { add(ListRow.Item(it.first, it.second)) }
        }
    }

    when {
        // Scrollable so that pull-to-refresh still works on an empty or unreachable folder
        all == null || rows.isEmpty() -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when {
                filter != 0 && all != null && media == null && vm.online -> SkeletonList()
                filter != 0 && all != null -> Text(
                    "No " + listOf("files", "photos", "videos", "PDFs")[filter] + " here or in the folders inside.",
                    color = Muted
                )
                all != null -> Text("This folder is empty.", color = Muted)
                vm.errorMessage == null -> SkeletonList()
            }
        }

        else -> LazyColumn(
            modifier = Modifier.fillMaxSize().fadingEdges(),
            state = scrollState,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 270.dp)
        ) {
            items(rows, key = { it.key }) { row ->
                if (row is ListRow.Header) {
                    SectionHeader(row.title, row.count)
                    return@items
                }
                val item = row as ListRow.Item
                val entry = item.entry
                val path = item.path
                // Where a file from further down lives
                val from = path.substringBeforeLast('/', "").takeIf { it != dir }?.substringAfterLast('/')
                val container = if (entry.isDirectory) {
                    Modifier.folderContainer(path, visibility)
                } else {
                    Modifier
                }
                fun open() {
                    feel(Feel.CLICK)
                    vm.openFolder(entry)
                }
                SwipeActions(
                    rightLabel = if (entry.isDirectory) "Open" else "Download",
                    leftLabel = if (path in favKey) "Unpin" else "Pin",
                    onSwipeRight = { if (entry.isDirectory) open() else vm.download(path) },
                    onSwipeLeft = { vm.toggleFavorite(path) },
                    modifier = Modifier.animateItem().then(container)
                ) {
                    EntryRow(
                        vm = vm,
                        entry = entry,
                        path = path,
                        transfer = if (entry.isDirectory) null else vm.downloadFor(path),
                        selected = vm.selected.contains(path),
                        favorite = path in favKey,
                        from = from,
                        onClick = {
                            if (!entry.isDirectory) feel(Feel.CLICK)
                            when {
                                vm.selected.isNotEmpty() -> vm.toggleSelect(path)
                                entry.isDirectory -> open()
                                isImage(entry.name) -> vm.viewer = ViewerState(
                                    images.map { Photo(it.first.name, it.second) },
                                    images.indexOfFirst { it.second == path }.coerceAtLeast(0)
                                )
                                isVideoFile(entry.name) -> vm.video = path
                                isPdf(entry.name) -> vm.pdf = path
                                else -> onSheet(entry, path)
                            }
                        },
                        onLongClick = {
                            feel(Feel.HOLD)
                            vm.toggleSelect(path)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentList(vm: CloudViewModel) {
    if (vm.recent.isEmpty()) {
        Text("No recent downloads yet.", color = Muted)
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 270.dp)
    ) {
        items(vm.recent, key = { it }) { remotePath ->
            PressableCard(
                modifier = Modifier.animateItem(),
                onClick = { vm.download(remotePath) }
            ) {
                Column {
                    Text(
                        remotePath.substringAfterLast('/'),
                        color = Bright,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${remotePath.substringBeforeLast('/', "Cloud drive")}  ·  tap to download again",
                        color = Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    vm: CloudViewModel,
    entry: Entry,
    path: String,
    transfer: Transfer?,
    selected: Boolean,
    favorite: Boolean,
    from: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    val isMedia = !entry.isDirectory && (isImage(entry.name) || isVideoFile(entry.name))

    Box(
        Modifier
            .fillMaxWidth()
            .pressFeedback(source)
            .clip(shape)
            .background(if (selected) Panel2 else Panel)
            .border(1.dp, if (selected) Accent else Line, shape)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Panel2),
                contentAlignment = Alignment.Center
            ) {
                val thumb = if (isMedia) {
                    rememberRemoteImage(
                        key = vm.imageKey("thumb", path),
                        sample = vm.prefs.thumbQuality.sample
                    ) { vm.thumbAt(path) }
                } else {
                    null
                }
                if (thumb != null) {
                    val shared = if (isImage(entry.name)) {
                        Modifier.photoThumb(path, visible = vm.viewer?.current != path)
                    } else {
                        Modifier
                    }
                    Image(
                        bitmap = thumb,
                        contentDescription = entry.name,
                        modifier = shared.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    if (isVideoFile(entry.name)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Bright)
                    }
                } else {
                    Icon(
                        imageVector = when {
                            entry.isDirectory -> Icons.Default.Folder
                            isVideoFile(entry.name) -> Icons.Default.Movie
                            isPdf(entry.name) -> Icons.Default.PictureAsPdf
                            else -> Icons.AutoMirrored.Filled.InsertDriveFile
                        },
                        contentDescription = null,
                        tint = if (entry.isDirectory) Bright else Muted,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    if (favorite) "★ ${entry.name}" else entry.name,
                    color = Bright,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle(entry) + if (from != null) " · $from" else "",
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            when {
                selected -> Icon(imageVector = Icons.Default.Done, contentDescription = null, tint = Accent)
                entry.isDirectory -> Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = Muted
                )
                else -> TransferBadge(transfer, Icons.Default.Download)
            }
        }
    }
}

/** Folders first, then pinned files, then by the chosen order. Each file comes with its path. */
private fun sortEntries(
    list: List<Pair<Entry, String>>,
    mode: SortMode,
    desc: Boolean,
    isFav: (String) -> Boolean
): List<Pair<Entry, String>> {
    val cmp: Comparator<Pair<Entry, String>> = when (mode) {
        SortMode.NAME -> compareBy<Pair<Entry, String>> { it.first.name.lowercase() }
        SortMode.DATE -> compareBy<Pair<Entry, String>> { it.first.modified }
        SortMode.SIZE -> compareBy<Pair<Entry, String>> { it.first.size }
        SortMode.TYPE -> compareBy<Pair<Entry, String>> { it.first.name.substringAfterLast('.', "").lowercase() }
    }
    val ordered = if (desc) cmp.reversed() else cmp
    return list.sortedWith(
        compareBy<Pair<Entry, String>> { !it.first.isDirectory }
            .thenBy { !isFav(it.second) }
            .then(ordered)
    )
}

private fun subtitle(entry: Entry): String {
    val date = formatDate(entry.modified)
    return if (entry.isDirectory) date else "${formatSize(entry.size)} · $date"
}

/** True if a file name matches the filter: 0 = all, 1 = photos, 2 = videos, 3 = PDFs. */
private fun matchesFilter(name: String, filter: Int): Boolean = when (filter) {
    1 -> isImage(name)
    2 -> isVideoFile(name)
    3 -> isPdf(name)
    else -> true
}

/** A row in the file list: a section heading, or a file or folder. */
private sealed class ListRow {
    abstract val key: String

    class Header(val title: String, val count: Int) : ListRow() {
        override val key: String get() = "header-$title"
    }

    class Item(val entry: Entry, val path: String) : ListRow() {
        override val key: String get() = path
    }
}

@Composable
private fun SectionHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title.uppercase(), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Text("$count", color = Muted, fontSize = 12.sp)
    }
}
