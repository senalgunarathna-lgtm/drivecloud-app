package com.drivecloud.app.ui.screens

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.components.DottedRing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** An open PDF. Android draws one page at a time, so access is taken in turns. */
private class Document(file: File) {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(descriptor)
    private val turn = Mutex()
    private var closed = false
    val pages: Int = renderer.pageCount

    suspend fun render(index: Int, width: Int): Bitmap? = turn.withLock {
        if (closed) return@withLock null
        withContext(Dispatchers.Default) {
            renderer.openPage(index).use { page ->
                val height = (width.toFloat() / page.width * page.height).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(android.graphics.Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    suspend fun close() = turn.withLock {
        if (!closed) {
            closed = true
            renderer.close()
            descriptor.close()
        }
    }
}

/** Reads a PDF from the drive. Pinch to zoom. */
@Composable
fun PdfReader(vm: CloudViewModel, path: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var document by remember(path) { mutableStateOf<Document?>(null) }
    var progress by remember(path) { mutableFloatStateOf(0f) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableFloatStateOf(0f) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(path) {
        val result = vm.load { api ->
            val folder = File(context.cacheDir, "pdf").apply { mkdirs() }
            // Only the last file read is kept
            val file = File(folder, "open-${path.hashCode()}.pdf")
            folder.listFiles()?.filter { it != file }?.forEach { it.delete() }
            if (path.startsWith("safe:")) File(path.removePrefix("safe:")).copyTo(file, overwrite = true)
            else api.download(
                path, 0,
                openOutput = { append -> FileOutputStream(file, append) },
                isCancelled = { false },
                onProgress = { done, total -> progress = done.toFloat() / total },
                viewing = true
            )
            Document(file)
        }
        result.onSuccess { document = it }
            .onFailure { error = it.message ?: "Can't open this PDF" }
    }

    DisposableEffect(path) {
        onDispose {
            val open = document
            if (open != null) kotlinx.coroutines.MainScope().launchClose(open)
        }
    }

    BackHandler(onBack = onClose)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF15191C))
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        val open = document
        if (open == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                if (error == null) {
                    DottedRing(progress, color = Color.White, busy = true) {
                        Text("${(progress * 100).toInt()}%", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Opening…", color = Color.White)
                } else {
                    Text(error.orEmpty(), color = Color.White, modifier = Modifier.padding(32.dp))
                }
            }
        } else {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 52.dp)
                    .clipToBounds()
                    .pointerInput(Unit) {
                        // Two fingers zoom; one finger is left alone so the pages still scroll
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val fingers = event.changes.count { it.pressed }
                                if (fingers == 0) break
                                if (fingers > 1 || scale > 1f) {
                                    val pan = event.calculatePan()
                                    if (fingers > 1) scale = (scale * event.calculateZoom()).coerceIn(1f, 3f)
                                    val limit = size.width * (scale - 1f) / 2f
                                    shift = (shift + pan.x).coerceIn(-limit, limit)
                                    if (fingers > 1) event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
            ) {
                val width = constraints.maxWidth
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = shift
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                    },
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 40.dp)
                ) {
                    items(open.pages) { index ->
                        val page by produceState<Bitmap?>(null, open, index) { value = open.render(index, width) }
                        val bitmap = page
                        if (bitmap == null) {
                            Box(Modifier.fillMaxWidth().aspectRatio(0.71f).background(Color.White.copy(alpha = 0.08f)))
                        } else {
                            Image(
                                bitmap.asImageBitmap(),
                                contentDescription = "Page ${index + 1}",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            )
                        }
                    }
                }
            }
        }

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
            if (open != null) {
                Text(
                    "${list.firstVisibleItemIndex + 1}/${open.pages}",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp
                )
            }
            IconButton(onClick = {
                vm.download(path)
                vm.showToast("Downloading")
            }) {
                Icon(Icons.Default.Download, contentDescription = "Download", tint = Color.White)
            }
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchClose(document: Document) {
    launch { document.close() }
}
