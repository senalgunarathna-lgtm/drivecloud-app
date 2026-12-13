package com.drivecloud.app.ui.screens

import com.drivecloud.app.ui.Page
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Collections
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.MediaFile
import com.drivecloud.app.smart.Category
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Panel2

private fun look(category: Category): Pair<ImageVector, Color> = when (category) {
    Category.PEOPLE -> Icons.Default.Face to Color(0xFF7FA6FF)
    Category.PETS -> Icons.Default.Pets to Color(0xFFFFB067)
    Category.FOOD -> Icons.Default.Restaurant to Color(0xFFFF7F9C)
    Category.NATURE -> Icons.Default.Landscape to Color(0xFF3DDC97)
    Category.VEHICLES -> Icons.Default.DirectionsCar to Color(0xFF5CC8FF)
    Category.SCREENSHOTS -> Icons.Default.Screenshot to Color(0xFFB794F6)
    Category.DOCUMENTS -> Icons.Default.Description to Color(0xFFFFD166)
    Category.OTHER -> Icons.Default.PhotoLibrary to Color(0xFF9FB3C8)
    Category.VIDEOS -> Icons.Default.Movie to Color(0xFFE58BE8)
    Category.PDFS -> Icons.Default.PictureAsPdf to Color(0xFFFF8A75)
}

/** The Smart tab: the whole drive sorted by what is in each picture. */
@Composable
fun SmartScreen(vm: CloudViewModel) {
    LaunchedEffect(vm.server.id, vm.server.drive, vm.online) { vm.sortLibrary() }

    BackHandler(enabled = vm.smartCategory != null) { vm.smartCategory = null }

    if (vm.galleryOpen) {
        GalleryGrid(vm) { vm.galleryOpen = false }
        return
    }

    AnimatedContent(
        targetState = vm.smartCategory,
        transitionSpec = {
            (fadeIn(tween(260)) + scaleIn(tween(300), initialScale = 0.92f)) togetherWith
                (fadeOut(tween(160)) + scaleOut(tween(200), targetScale = 1.04f))
        },
        label = "category"
    ) { category ->
        if (category == null) Overview(vm) else CategoryGrid(vm, category)
    }
}

@Composable
private fun Overview(vm: CloudViewModel) {
    val library = vm.library
    val shown = Category.entries.filter { library.filesIn(it).isNotEmpty() }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 200.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Photos", style = MaterialTheme.typography.headlineMedium, color = Bright)
                    Text("Sorted by your PC. Nothing is sent to an AI service.", color = Muted, fontSize = 12.sp)
                }
                IconButton(onClick = { vm.sortLibrary() }, enabled = !library.running) {
                    Icon(Icons.Default.Refresh, contentDescription = "Look again", tint = Bright)
                }
            }
        }

        // The whole drive as a gallery, and its documents, one tap away
        item {
            val count = (library.media?.images?.size ?: 0) + (library.media?.videos?.size ?: 0)
            ShortcutCard(Icons.Default.PhotoLibrary, "Gallery", "$count by month") { vm.galleryOpen = true }
        }
        if (vm.server.canWrite) {
            item {
                ShortcutCard(Icons.Default.Collections, "Albums", "${vm.albums.albums.size} albums") {
                    vm.page = Page.ALBUMS
                }
            }
            item {
                ShortcutCard(Icons.Default.Favorite, "Favorites", "${vm.favorites.size} saved") {
                    vm.page = Page.ALBUMS
                }
            }
        }
        item {
            ShortcutCard(Icons.Default.PictureAsPdf, "PDFs", "${library.media?.pdfs?.size ?: 0} documents") {
                vm.smartCategory = Category.PDFS
            }
        }

        if (library.running && library.total > library.done) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    DottedRing(
                        progress = library.done.toFloat() / library.total.coerceAtLeast(1),
                        diameter = 150.dp,
                        color = Accent,
                        busy = true
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${library.done}", color = Bright, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Text("of ${library.total}", color = Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Your PC is sorting your photos…", color = Muted, fontSize = 13.sp)
                }
            }
        }

        library.error?.let {
            item(span = { GridItemSpan(maxLineSpan) }) { Text(it, color = Muted, fontSize = 13.sp) }
        }

        if (shown.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    library.running -> Box(Modifier.fillMaxWidth().height(240.dp)) {
                        LoadingPattern("Looking through the drive…")
                    }
                    library.error == null -> Text("No photos, videos or PDFs found.", color = Muted)
                }
            }
        }

        itemsIndexed(shown, key = { _, it -> it.name }) { index, category ->
            CategoryTile(vm, category, index, Modifier.animateItem())
        }
    }
}

@Composable
private fun ShortcutCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    line: String,
    onClick: () -> Unit
) {
    val feel = rememberFeel()
    Column(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(24.dp))
            .clickable {
                feel(Feel.CLICK)
                onClick()
            }
            .padding(18.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(10.dp))
        Text(title, color = Bright, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Text(line, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun CategoryTile(vm: CloudViewModel, category: Category, index: Int, modifier: Modifier) {
    val (icon, color) = look(category)
    val files = vm.library.filesIn(category)
    val entrance = remember { androidx.compose.animation.core.Animatable(0f) }
    val delay = motionMs(index * 60)
    val duration = motionMs(420)
    LaunchedEffect(Unit) { entrance.animateTo(1f, tween(duration, delay)) }

    GradientTile(
        color,
        modifier.graphicsLayer {
            alpha = entrance.value
            translationY = (1f - entrance.value) * 40.dp.toPx()
        },
        onClick = { vm.smartCategory = category }
    ) {
        TileTitle(icon, category.label)
        Spacer(Modifier.height(8.dp))
        Text("${files.size}", color = Bright, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { i ->
                Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))) {
                    files.getOrNull(i)?.let { Thumbnail(vm, it, category, Modifier.fillMaxSize()) }
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(vm: CloudViewModel, file: MediaFile, category: Category, modifier: Modifier) {
    val bitmap = if (category == Category.PDFS) {
        null
    } else {
        rememberRemoteImage(key = vm.imageKey("thumb", file.path), sample = vm.prefs.thumbQuality.sample) {
            vm.thumbAt(file.path)
        }
    }
    Box(modifier.background(Panel2), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(look(category).first, contentDescription = null, tint = Muted)
        }
    }
}

@Composable
private fun CategoryGrid(vm: CloudViewModel, category: Category) {
    val files = vm.library.filesIn(category)

    fun open(file: MediaFile) {
        when (category) {
            Category.VIDEOS -> vm.video = file.path
            Category.PDFS -> vm.pdf = file.path
            else -> vm.viewer = ViewerState(
                files.map { Photo(it.path.substringAfterLast('/'), it.path) },
                files.indexOf(file).coerceAtLeast(0)
            )
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.smartCategory = null }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Bright)
            }
            Spacer(Modifier.width(6.dp))
            Text(category.label, style = MaterialTheme.typography.titleLarge, color = Bright, modifier = Modifier.weight(1f))
            Text("${files.size}", color = Muted)
        }
        val columns = if (category == Category.PDFS) 2 else 3
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize().fadingEdges(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 200.dp)
        ) {
            items(files, key = { it.path }) { file ->
                Column(Modifier.animateItem().clip(RoundedCornerShape(16.dp)).clickable { open(file) }) {
                    Thumbnail(
                        vm, file, category,
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                    )
                    if (category == Category.PDFS || category == Category.VIDEOS) {
                        Text(
                            file.path.substringAfterLast('/'),
                            color = Bright,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(4.dp)
                        )
                    }
                }
            }
        }
    }
}
