package app.mozaic.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import app.mozaic.logic.rgbToLab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

data class Photo(val id: Long, val modified: Long, val album: String) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
}

const val SAVED_ALBUM = "Mozaic"
const val THUMB = 128

fun queryPhotos(context: Context): List<Photo> {
    val columns = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME
    )
    val out = ArrayList<Photo>()
    context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, columns, null, null,
        MediaStore.Images.Media.DATE_ADDED + " DESC"
    )?.use { c ->
        while (c.moveToNext()) out.add(Photo(c.getLong(0), c.getLong(1), c.getString(2) ?: "Other"))
    }
    return out
}

fun thumbFile(context: Context, id: Long) = File(File(context.filesDir, "thumbs"), "$id.jpg")

/** Decodes a photo, upright, with its short side close to [shortSide] pixels. */
fun decodeSampled(context: Context, uri: Uri, shortSide: Int): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val s = minOf(info.size.width, info.size.height)
            if (s > shortSide) {
                val k = shortSide.toFloat() / s
                decoder.setTargetSize(
                    maxOf(1, (info.size.width * k).toInt()),
                    maxOf(1, (info.size.height * k).toInt())
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= shortSide) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    } ?: error("Cannot read photo")
    // Android 8 does not apply camera rotation by itself.
    val degrees = context.contentResolver.query(
        uri, arrayOf(MediaStore.Images.Media.ORIENTATION), null, null, null
    )?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
    if (degrees == 0) return bitmap
    val m = Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
}

fun centerSquare(src: Bitmap, size: Int): Bitmap {
    val s = minOf(src.width, src.height)
    val square = Bitmap.createBitmap(src, (src.width - s) / 2, (src.height - s) / 2, s, s)
    return Bitmap.createScaledBitmap(square, size, size, true)
}

private fun indexOne(context: Context, photo: Photo): PhotoRow? = try {
    val raw = if (Build.VERSION.SDK_INT >= 29) {
        context.contentResolver.loadThumbnail(photo.uri, Size(THUMB * 2, THUMB * 2), null)
    } else {
        decodeSampled(context, photo.uri, THUMB)
    }
    val thumb = centerSquare(raw, THUMB)
    val file = thumbFile(context, photo.id)
    file.parentFile?.mkdirs()
    file.outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    val pixels = IntArray(THUMB * THUMB)
    thumb.getPixels(pixels, 0, THUMB, 0, 0, THUMB, THUMB)
    var r = 0L
    var g = 0L
    var b = 0L
    for (p in pixels) {
        r += Color.red(p)
        g += Color.green(p)
        b += Color.blue(p)
    }
    val ar = (r / pixels.size).toInt()
    val ag = (g / pixels.size).toInt()
    val ab = (b / pixels.size).toInt()
    val lab = rgbToLab(ar, ag, ab)
    val lum = 0.2126f * ar + 0.7152f * ag + 0.0722f * ab
    PhotoRow(photo.id, photo.modified, ar, ag, ab, lum, lab.l, lab.a, lab.b)
} catch (e: Exception) {
    null // Unreadable or corrupt photo: skip it.
} catch (e: OutOfMemoryError) {
    null
}

/** Indexes only new or changed photos and forgets deleted ones. */
suspend fun indexPhotos(context: Context, onProgress: (Int, Int) -> Unit) = withContext(Dispatchers.IO) {
    val dao = Db.get(context).photos()
    val photos = queryPhotos(context).filter { it.album != SAVED_ALBUM }
    val known = dao.all().associateBy { it.id }
    val present = photos.map { it.id }.toHashSet()
    val gone = known.keys.filter { it !in present }
    gone.chunked(500).forEach { dao.delete(it) }
    gone.forEach { thumbFile(context, it).delete() }

    val todo = photos.filter {
        known[it.id]?.modified != it.modified || !thumbFile(context, it.id).exists()
    }
    var done = 0
    for (batch in todo.chunked(4)) {
        coroutineContext.ensureActive()
        val rows = coroutineScope {
            batch.map { async { indexOne(context, it) } }.awaitAll().filterNotNull()
        }
        dao.upsert(rows)
        done += batch.size
        onProgress(done, todo.size)
    }
}
