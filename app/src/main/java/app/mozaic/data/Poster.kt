package app.mozaic.data

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.graphics.PathParser
import app.mozaic.logic.placeIn
import app.mozaic.logic.thingIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val sketches = mapOf(
    "tower" to "M35 90V20h30v70M30 90h40M50 20V4M42 32h16M42 46h16M42 60h16M42 74h16",
    "arch" to "M15 90V25h70v65M8 90h84M35 90V55a15 15 0 0130 0v35M12 25h76M25 15h50v10",
    "hills" to "M5 75L35 25l18 30 14-20 28 40zM10 88q10-6 20 0t20 0t20 0t20 0",
    "palm" to "M48 90q6-35 2-55M50 35q-20-15-35 2M50 35q20-18 36 0M50 35q-6-26-26-22M50 35q8-26 28-20M10 90h80",
    "pagoda" to "M30 90V74h40v16M20 74h60L68 62H32zM36 62V50h28v12M26 50h48L62 38H38zM42 38V28h16v10M34 28h32L50 12z",
    "spire" to "M20 90q22-30 28-85h4q6 55 28 85M32 66h36M40 42h20",
    "cup" to "M28 30h44l-6 60H34zM24 20h52v10H24zM32 48h36M34 68h32",
    "car" to "M8 66V52l14-4 12-18h32l16 18 12 4v14zM38 34v14H28M50 34v14h22M19 68a9 9 0 1018 0a9 9 0 10-18 0M63 68a9 9 0 1018 0a9 9 0 10-18 0",
    "watch" to "M26 50a24 24 0 1048 0a24 24 0 10-48 0M50 36v14l10 6M38 30l4-22h16l4 22M38 70l4 22h16l4-22",
    "phone" to "M30 8h40v84H30zM43 17h14",
    "food" to "M15 45q35-35 70 0zM15 55h70M18 65h64q-4 14-16 14H34q-12 0-16-14z"
)

private const val INK = 0xFF1D2F6F.toInt()

private fun Canvas.words(text: String, x: Float, y: Float, size: Float, color: Int, width: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("casual", Typeface.BOLD)
    }
    val measured = paint.measureText(text)
    if (measured > width) paint.textSize = size * width / measured
    drawText(text, x, y, paint)
}

@SuppressLint("RestrictedApi")
private fun Canvas.sketch(name: String, x: Float, y: Float) {
    val path = PathParser.createPathFromPathData(sketches.getValue(name))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeJoin = Paint.Join.ROUND
        color = INK
    }
    save()
    translate(x, y)
    scale(3f, 3f)
    drawPath(path, paint)
    restore()
}

private fun Canvas.flag(code: String, x: Float, y: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun box(l: Float, t: Float, w: Float, h: Float, color: Long) {
        paint.color = color.toInt()
        drawRect(x + l, y + t, x + l + w, y + t + h, paint)
    }
    fun dot(cx: Float, cy: Float, r: Float, color: Long) {
        paint.color = color.toInt()
        drawCircle(x + cx, y + cy, r, paint)
    }
    box(-4f, -4f, 188f, 128f, 0xFFBBBBBB)
    when (code) {
        "in" -> {
            box(0f, 0f, 180f, 40f, 0xFFFF9933); box(0f, 40f, 180f, 40f, 0xFFFFFFFF); box(0f, 80f, 180f, 40f, 0xFF138808)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f; dot(90f, 60f, 17f, 0xFF000088)
        }
        "pk" -> {
            box(0f, 0f, 180f, 120f, 0xFF01411C); box(0f, 0f, 45f, 120f, 0xFFFFFFFF)
            dot(111f, 60f, 33f, 0xFFFFFFFF); dot(123f, 51f, 30f, 0xFF01411C); dot(138f, 36f, 9f, 0xFFFFFFFF)
        }
        "cn" -> { box(0f, 0f, 180f, 120f, 0xFFDE2910); words("\u2605", x + 40f, y + 62f, 60f, 0xFFFFDE00.toInt(), 70f) }
        "jp" -> { box(0f, 0f, 180f, 120f, 0xFFFFFFFF); dot(90f, 60f, 36f, 0xFFBC002D) }
        "ae" -> {
            box(0f, 0f, 180f, 40f, 0xFF00732F); box(0f, 40f, 180f, 40f, 0xFFFFFFFF); box(0f, 80f, 180f, 40f, 0xFF000000)
            box(0f, 0f, 45f, 120f, 0xFFFF0000)
        }
        "fr" -> { box(0f, 0f, 60f, 120f, 0xFF0055A4); box(60f, 0f, 60f, 120f, 0xFFFFFFFF); box(120f, 0f, 60f, 120f, 0xFFEF4135) }
    }
}

private fun wrap(text: String): List<String> {
    val lines = mutableListOf("")
    for (word in text.split(' ')) {
        val joined = (lines.last() + " " + word).trim()
        if (joined.length > 26 && lines.last().isNotEmpty()) lines.add(word) else lines[lines.lastIndex] = joined
    }
    return lines.take(3)
}

/** A scrapbook page: the photo as it is, with the prediction written and drawn around it. */
private fun drawPoster(photo: Bitmap, star: String, action: String, date: String): Bitmap {
    val out = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawColor(0xFFF6ECD8.toInt())

    canvas.save()
    canvas.rotate(-2f, 540f, 560f)
    paint.color = Color.WHITE
    canvas.drawRect(120f, 90f, 960f, 1080f, paint)
    val s = minOf(photo.width, photo.height)
    val left = (photo.width - s) / 2
    val top = (photo.height - s) / 2
    canvas.drawBitmap(photo, Rect(left, top, left + s, top + s), RectF(150f, 120f, 930f, 900f), paint)
    canvas.words("My prediction", 540f, 975f, 58f, 0xFF333333.toInt(), 760f)
    canvas.words(date, 540f, 1045f, 44f, 0xFF666666.toInt(), 760f)
    canvas.restore()

    paint.color = 0xFF8A6234.toInt()
    canvas.drawRoundRect(RectF(60f, 1125f, 1020f, 1335f), 18f, 18f, paint)
    paint.color = 0xFF26332C.toInt()
    canvas.drawRoundRect(RectF(78f, 1143f, 1002f, 1317f), 10f, 10f, paint)
    canvas.words("You will think of", 540f, 1200f, 40f, 0xFFCFE3D6.toInt(), 880f)
    canvas.words(star, 540f, 1285f, 74f, Color.WHITE, 880f)

    wrap(action).forEachIndexed { i, line ->
        canvas.words(line, 540f, 1405f + i * 68f, 54f, 0xFF8A1C3C.toInt(), 960f)
    }
    placeIn(action)?.let {
        canvas.sketch(it.sketch, 90f, 1560f)
        canvas.words(it.label, 240f, 1860f, 38f, 0xFF222222.toInt(), 420f)
        canvas.words(it.region, 240f, 1905f, 38f, 0xFF222222.toInt(), 420f)
        canvas.flag(it.flag, 450f, 1620f)
    }
    thingIn(action)?.let { (drawing, label) ->
        canvas.sketch(drawing, 690f, 1560f)
        canvas.words(label, 840f, 1895f, 48f, 0xFF222222.toInt(), 360f)
    }
    return out
}

/** Makes the page and adds it to the gallery, dated one month back. */
suspend fun savePoster(context: Context, photo: Uri, star: String, action: String) = withContext(Dispatchers.IO) {
    val then = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.time
    val poster = drawPoster(
        decodeSampled(context, photo, 1080), star, action,
        SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(then)
    )
    val file = File(context.cacheDir, "poster.jpg")
    file.outputStream().use { poster.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    val stamp = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(then)
    val offset = SimpleDateFormat("XXX", Locale.US).format(Date())
    ExifInterface(file.path).apply {
        setAttribute(ExifInterface.TAG_DATETIME, stamp)
        setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, stamp)
        setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, stamp)
        setAttribute("OffsetTime", offset)
        setAttribute("OffsetTimeOriginal", offset)
        saveAttributes()
    }
    file.setLastModified(then.time)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(then) + ".jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.DATE_TAKEN, then.time)
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + SAVED_ALBUM)
        }
    }
    val target = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Could not create the picture")
    context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        ?: error("Could not write the picture")
    file.delete()
    poster.recycle()
}
