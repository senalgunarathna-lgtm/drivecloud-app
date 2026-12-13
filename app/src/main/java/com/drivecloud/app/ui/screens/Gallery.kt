package com.drivecloud.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.drivecloud.app.data.MediaFile
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.Panel2
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Every photo and video on the drive, newest first, under a heading for each month. */
@Composable
fun GalleryGrid(vm: CloudViewModel, onBack: () -> Unit) {
    val media = vm.library.media
    val feel = rememberFeel()
    var columns by remember { mutableIntStateOf(3) }
    BackHandler(onBack = onBack)

    val images = media?.images.orEmpty()
    val videos = media?.videos.orEmpty()
    val months = remember(images, videos) {
        val month = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        (images + videos).sortedByDescending { it.modified }
            .groupBy { month.format(Date((it.modified * 1000).toLong())) }
    }
    val videoPaths = remember(videos) { videos.map { it.path }.toSet() }
    val pictures = remember(months) { months.values.flatten().filter { it.path !in videoPaths } }

    fun open(file: MediaFile) {
        feel(Feel.CLICK)
        if (file.path in videoPaths) {
            vm.video = file.path
        } else {
            vm.viewer = ViewerState(
                pictures.map { Photo(it.path.substringAfterLast('/'), it.path) },
                pictures.indexOf(file).coerceAtLeast(0)
            )
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Bright)
            }
            Spacer(Modifier.width(6.dp))
            Text("Gallery", style = MaterialTheme.typography.titleLarge, color = Bright, modifier = Modifier.weight(1f))
            Text("${images.size + videos.size}", color = Muted)
            IconButton(onClick = {
                feel(Feel.TICK)
                columns = if (columns == 5) 3 else columns + 1
            }) { Icon(Icons.Default.GridView, contentDescription = "Size of pictures", tint = Bright) }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize().fadingEdges(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            contentPadding = PaddingValues(bottom = 200.dp)
        ) {
            months.forEach { (month, files) ->
                item(key = "month-$month", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        month,
                        color = Bright,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp, start = 4.dp)
                    )
                }
                items(files, key = { it.path }) { file ->
                    val picture = rememberRemoteImage(
                        key = vm.imageKey("thumb", file.path), sample = vm.prefs.thumbQuality.sample
                    ) { vm.thumbAt(file.path) }
                    Box(
                        Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Panel2)
                            .clickable { open(file) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (picture != null) {
                            Image(picture, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        if (file.path in videoPaths) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Video", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}
