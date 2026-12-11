package io.github.kifkif_scrapbook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Each item can have up to this many photos: pick the important ones. */
const val MAX_PHOTOS = 3

/** Photos that can be picked at once for a new Photo item, each becoming its own polaroid. */
const val MAX_IMPORT = 20

/** Longest side of a saved photo, in pixels: sharp on any phone, much lighter than the original. */
private const val SAVED_PHOTO_PX = 2000

// ------------------------------------------------------------------ saving

/**
 * Copies a photo the user picked into KifKif's private folder, shrunk to
 * [SAVED_PHOTO_PX] and turned the right way up. Returns its path, or null if
 * it couldn't be read. Runs on a background thread.
 */
suspend fun savePhotoShrunk(context: Context, source: Uri, folder: String = "photos"): String? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        // Decode roughly at the target size first (cheap), then scale exactly.
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SAVED_PHOTO_PX) sample *= 2
        val decoded = resolver.openInputStream(source)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null

        val longSide = maxOf(decoded.width, decoded.height)
        val scale = if (longSide > SAVED_PHOTO_PX) SAVED_PHOTO_PX.toFloat() / longSide else 1f

        // Phones often store photos sideways with a "rotate me" note (EXIF): apply it.
        val rotation = resolver.openInputStream(source)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation)
        }
        val finalBitmap = if (scale == 1f && rotation == 0f) decoded
        else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)

        val dir = File(context.filesDir, folder).apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        file.outputStream().use { finalBitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        file.absolutePath
    }.onFailure { Log.w("KifKifPhotos", "Couldn't save photo: ${it.javaClass.simpleName}") }.getOrNull()
}

/**
 * Deletes photo files no item uses anymore (removed with ✕, replaced, or from a
 * deleted item). Only files older than 10 minutes, and never when the item list
 * is empty, as a safety net.
 */
suspend fun cleanUnusedPhotos(context: Context, entries: List<Entry>) = withContext(Dispatchers.IO) {
    if (entries.isEmpty()) return@withContext
    val used = entries.flatMap { it.photos }.map { File(it).name }.toSet()
    val tenMinutesAgo = System.currentTimeMillis() - 10 * 60_000L
    File(context.filesDir, "photos").listFiles()?.forEach { f ->
        if (f.isFile && f.name !in used && f.lastModified() < tenMinutesAgo) f.delete()
    }
}

// ------------------------------------------------------------------ picking (in the add / edit window)

/**
 * The photos of an item being added or edited: small thumbnails with ✕,
 * long-press one to make it the cover (first), and a "+ photo" tile while
 * there's room.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoPickerRow(
    photos: List<String>,
    busy: Boolean,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onMakeCover: (String) -> Unit,
    /** Most photos allowed here: [MAX_PHOTOS] on an item, [MAX_IMPORT] when importing several polaroids. */
    max: Int = MAX_PHOTOS
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            photos.forEachIndexed { index, path ->
                Box {
                    PhotoSquare(
                        path,
                        Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .then(if (index == 0) Modifier.border(2.dp, coral, RoundedCornerShape(8.dp)) else Modifier)
                            .combinedClickable(onClick = {}, onLongClick = { onMakeCover(path) })
                    )
                    // ✕ to remove
                    Surface(
                        onClick = { onRemove(path) },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) { Text("✕", fontSize = 11.sp, color = ink) }
                    }
                }
            }
            if (busy) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            } else if (photos.size < max) {
                Surface(
                    onClick = onAdd,
                    shape = RoundedCornerShape(8.dp),
                    color = coral.copy(alpha = 0.1f),
                    modifier = Modifier.size(72.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("+ photo", color = coral, fontSize = 14.sp)
                    }
                }
            }
        }
        Text(
            when {
                max > MAX_PHOTOS && photos.isEmpty() -> "Up to $max photos, as one post (up to $MAX_PHOTOS) or one polaroid each"
                max > MAX_PHOTOS -> "${photos.size} of $max photos"
                photos.isEmpty() -> "Up to $MAX_PHOTOS photos (optional)"
                photos.size == 1 -> "1 of $MAX_PHOTOS photos"
                else -> "${photos.size} of $MAX_PHOTOS photos · long-press one to make it the cover"
            },
            color = Color.Gray,
            fontSize = 12.sp
        )
    }
}

/** A photo cropped to fill a square (or whatever [modifier] gives it). */
@Composable
fun PhotoSquare(path: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { decodeSampled(context, path, 300) }
    }
    Box(modifier.background(Color(0xFFFFE5E1)), contentAlignment = Alignment.Center) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

// ------------------------------------------------------------------ viewing

/**
 * The photos of an item, in the details window: swipe left/right, dots show
 * the current position, tap to see the photo full screen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoGallery(photos: List<String>) {
    if (photos.isEmpty()) return
    var fullScreen by remember { mutableStateOf<String?>(null) }
    val pager = rememberPagerState { photos.size }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(state = pager, pageSpacing = 8.dp) { page ->
            FittedPhoto(
                photos[page],
                Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { fullScreen = photos[page] }
            )
        }
        if (photos.size > 1) {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                photos.indices.forEach { i ->
                    Box(
                        Modifier
                            .size(if (i == pager.currentPage) 8.dp else 6.dp)
                            .background(if (i == pager.currentPage) coral else Color.LightGray, CircleShape)
                    )
                }
            }
        }
    }
    fullScreen?.let { path ->
        Dialog(onDismissRequest = { fullScreen = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).clickable { fullScreen = null },
                contentAlignment = Alignment.Center
            ) {
                FittedPhoto(path, Modifier.fillMaxSize(), large = true)
            }
        }
    }
}

/** A whole photo, never cropped (letterboxed if needed). */
@Composable
private fun FittedPhoto(path: String, modifier: Modifier = Modifier, large: Boolean = false) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, path, large) {
        value = withContext(Dispatchers.IO) { decodeSampled(context, path, if (large) 2000 else 1000) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) {
            Image(b.asImageBitmap(), contentDescription = "Photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
    }
}
