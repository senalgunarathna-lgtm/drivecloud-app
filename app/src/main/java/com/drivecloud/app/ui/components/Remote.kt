package com.drivecloud.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val previewCache = object : LruCache<String, Bitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
}

private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "dng")
private val videoExtensions = setOf("mp4", "mov", "m4v", "mkv", "avi")

fun isPdf(name: String): Boolean = name.endsWith(".pdf", ignoreCase = true)

fun isImage(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in imageExtensions

fun isVideo(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in videoExtensions

fun previewCacheKb(): Int = previewCache.size()

fun clearPreviewCache() = previewCache.evictAll()

/** Turns a photo the way the camera held it, using the rotation tag stored in the file. */
private fun upright(bitmap: Bitmap, bytes: ByteArray): Bitmap {
    val orientation = runCatching {
        ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> return bitmap
    }
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

@Composable
fun rememberRemoteImage(
    key: String,
    sample: Int = 1,
    load: suspend () -> ByteArray?
): ImageBitmap? {
    var bitmap by remember(key) { mutableStateOf<ImageBitmap?>(previewCache.get(key)?.asImageBitmap()) }

    LaunchedEffect(key) {
        if (bitmap == null) {
            val decoded = withContext(Dispatchers.IO) {
                previewCache.get(key) ?: load()?.let { bytes ->
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                        ?.let { upright(it, bytes) }
                        ?.also { previewCache.put(key, it) }
                }
            }
            bitmap = decoded?.asImageBitmap()
        }
    }
    return bitmap
}