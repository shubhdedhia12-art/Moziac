package app.mozaic.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.mozaic.logic.Lab
import app.mozaic.logic.matchTiles
import app.mozaic.logic.rgbToLab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.roundToInt

class Mosaic(
    val title: String,
    val cols: Int,
    val rows: Int,
    val ids: LongArray,
    val atlas: Bitmap,
    val cellPx: Int,
    val portrait: Bitmap
)

fun mosaicDir(context: Context) = File(context.filesDir, "mosaics").apply { mkdirs() }

private fun fileKey(title: String) =
    title.replace(Regex("[^\\p{L}\\p{N}]+"), "_").take(40) + "_" + title.hashCode()

suspend fun buildMosaic(
    context: Context,
    person: Person,
    cols: Int,
    onProgress: (String, Float) -> Unit
): Mosaic = withContext(Dispatchers.Default) {
    val tiles = Db.get(context).photos().all().filter { thumbFile(context, it.id).exists() }
    require(tiles.size >= 20) {
        "Mozaic needs at least 20 readable photos (found ${tiles.size}). Allow access to all photos."
    }

    onProgress("Fetching portrait", 0.05f)
    val key = fileKey(person.title)
    val portraitFile = File(mosaicDir(context), "$key.jpg")
    if (!portraitFile.exists()) {
        withContext(Dispatchers.IO) { portraitFile.writeBytes(download(person.imageUrl)) }
    }
    val portrait = BitmapFactory.decodeFile(portraitFile.path)
        ?: run { portraitFile.delete(); error("The portrait could not be read. Try again.") }
    val rows = (cols * portrait.height.toFloat() / portrait.width).roundToInt().coerceIn(cols / 2, cols * 2)

    onProgress("Analysing portrait", 0.15f)
    val small = Bitmap.createScaledBitmap(portrait, cols * 4, rows * 4, true)
    val cells = ArrayList<Lab>(cols * rows)
    val block = IntArray(16)
    for (y in 0 until rows) for (x in 0 until cols) {
        small.getPixels(block, 0, 4, x * 4, y * 4, 4, 4)
        cells.add(
            rgbToLab(
                block.sumOf { Color.red(it) } / 16,
                block.sumOf { Color.green(it) } / 16,
                block.sumOf { Color.blue(it) } / 16
            )
        )
    }

    // The cache is reused only while the photo library is unchanged.
    val signature = tiles.fold(0L) { acc, p -> acc * 31 + p.id + p.modified }
    val cache = File(mosaicDir(context), "${key}_$cols.bin")
    var ids: LongArray? = null
    if (cache.exists()) {
        runCatching {
            DataInputStream(cache.inputStream().buffered()).use { input ->
                if (input.readLong() == signature) {
                    val n = input.readInt()
                    if (n == cells.size) ids = LongArray(n) { input.readLong() }
                }
            }
        }
    }
    val arrangement = ids ?: run {
        val job = coroutineContext
        val picks = matchTiles(cells, cols, tiles.map { Lab(it.l, it.labA, it.labB) }) { done ->
            job.ensureActive()
            onProgress("Matching your photos", 0.2f + 0.6f * done / cells.size)
        }
        val chosen = LongArray(picks.size) { tiles[picks[it]].id }
        DataOutputStream(cache.outputStream().buffered()).use { out ->
            out.writeLong(signature)
            out.writeInt(chosen.size)
            chosen.forEach { out.writeLong(it) }
        }
        chosen
    }

    // One overview bitmap, sized so that it stays well under 25 MB.
    val cellPx = minOf(THUMB, 2048 / cols, 3072 / rows)
    val atlas = Bitmap.createBitmap(cols * cellPx, rows * cellPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(atlas)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val positions = arrangement.indices.groupBy { arrangement[it] }
    var drawn = 0
    for ((id, places) in positions) {
        ensureActive()
        val thumb = BitmapFactory.decodeFile(thumbFile(context, id).path) ?: continue
        for (i in places) {
            val left = (i % cols) * cellPx
            val top = (i / cols) * cellPx
            canvas.drawBitmap(thumb, null, Rect(left, top, left + cellPx, top + cellPx), paint)
        }
        thumb.recycle()
        if (drawn++ % 50 == 0) onProgress("Assembling", 0.8f + 0.2f * drawn / positions.size)
    }
    Mosaic(person.title, cols, rows, arrangement, atlas, cellPx, portrait)
}

/** Saves the overview, with the current overlay, to Pictures/Mozaic. */
suspend fun saveToGallery(context: Context, mosaic: Mosaic, overlay: Float) = withContext(Dispatchers.IO) {
    val out = mosaic.atlas.copy(Bitmap.Config.ARGB_8888, true)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (overlay * 255).toInt() }
    Canvas(out).drawBitmap(mosaic.portrait, null, Rect(0, 0, out.width, out.height), paint)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "mozaic_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + SAVED_ALBUM)
        }
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Could not create the file")
    context.contentResolver.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        ?: error("Could not write the file")
    out.recycle()
}
