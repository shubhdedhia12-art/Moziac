package app.mozaic.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import app.mozaic.data.Photo
import app.mozaic.data.decodeSampled

private const val WIDE = 1080
private const val TALL = 2160

// Each layout lists its panels as left, top, width, height in sixths of the picture.
private val layouts = listOf(
    listOf(intArrayOf(0, 0, 3, 3), intArrayOf(3, 0, 3, 3), intArrayOf(0, 3, 3, 3), intArrayOf(3, 3, 3, 3)),
    listOf(intArrayOf(0, 0, 4, 6), intArrayOf(4, 0, 2, 3), intArrayOf(4, 3, 2, 3)),
    listOf(intArrayOf(0, 0, 6, 3), intArrayOf(0, 3, 2, 3), intArrayOf(2, 3, 2, 3), intArrayOf(4, 3, 2, 3))
)

/** A tall, screen-filling picture made of several photos, each cropped to fill its panel. */
fun makeCollage(context: Context, photos: List<Photo>, style: Int): Bitmap {
    val out = Bitmap.createBitmap(WIDE, TALL, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(Color.WHITE)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val unit = WIDE / 6
    val row = TALL / 6
    layouts[style % layouts.size].forEachIndexed { i, (x, y, w, h) ->
        val photo = photos[i % photos.size]
        val bitmap = try {
            decodeSampled(context, photo.uri, 720)
        } catch (e: Exception) {
            return@forEachIndexed
        } catch (e: OutOfMemoryError) {
            return@forEachIndexed
        }
        val target = Rect(x * unit + 5, y * row + 5, (x + w) * unit - 5, (y + h) * row - 5)
        val ratio = target.width().toFloat() / target.height()
        val cropW = minOf(bitmap.width, (bitmap.height * ratio).toInt())
        val cropH = minOf(bitmap.height, (bitmap.width / ratio).toInt())
        val left = (bitmap.width - cropW) / 2
        val top = (bitmap.height - cropH) / 2
        canvas.drawBitmap(bitmap, Rect(left, top, left + cropW, top + cropH), target, paint)
    }
    return out
}
