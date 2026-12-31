package app.mozaic.logic

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.random.Random

/** CIELAB colour (D65 white point). */
data class Lab(val l: Float, val a: Float, val b: Float)

private val linear = FloatArray(256) { i ->
    val c = i / 255.0
    (if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)).toFloat()
}

private fun f(t: Double): Double = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116.0

fun rgbToLab(r: Int, g: Int, b: Int): Lab {
    val lr = linear[r]
    val lg = linear[g]
    val lb = linear[b]
    val fx = f((0.4124 * lr + 0.3576 * lg + 0.1805 * lb) / 0.95047)
    val fy = f(0.2126 * lr + 0.7152 * lg + 0.0722 * lb)
    val fz = f((0.0193 * lr + 0.1192 * lg + 0.9505 * lb) / 1.08883)
    return Lab((116 * fy - 16).toFloat(), (500 * (fx - fy)).toFloat(), (200 * (fy - fz)).toFloat())
}

/**
 * Picks one tile index per cell. Lightness counts double because it carries the face shape.
 * Reuse costs extra, and a photo is strongly discouraged within [radius] cells of itself.
 */
fun matchTiles(
    cells: List<Lab>,
    cols: Int,
    tiles: List<Lab>,
    radius: Int = 2,
    onProgress: (Int) -> Unit = {}
): IntArray {
    require(tiles.isNotEmpty()) { "No photos to build with" }
    val rows = cells.size / cols
    val result = IntArray(cells.size) { -1 }
    val uses = IntArray(tiles.size)
    val fairShare = cells.size.toFloat() / tiles.size
    val blocked = IntArray(tiles.size) { -1 }
    // Random order spreads the best photos over the whole picture instead of the top rows.
    val order = cells.indices.shuffled(Random(7))
    for ((done, cell) in order.withIndex()) {
        val x = cell % cols
        val y = cell / cols
        for (yy in maxOf(0, y - radius)..minOf(rows - 1, y + radius)) {
            for (xx in maxOf(0, x - radius)..minOf(cols - 1, x + radius)) {
                val t = result[yy * cols + xx]
                if (t >= 0) blocked[t] = cell
            }
        }
        val want = cells[cell]
        var best = 0
        var bestCost = Float.MAX_VALUE
        for (i in tiles.indices) {
            val t = tiles[i]
            val dl = abs(want.l - t.l) * 2f
            val da = want.a - t.a
            val db = want.b - t.b
            var cost = dl * dl + da * da + db * db
            cost += 60f * uses[i] / maxOf(1f, fairShare)
            if (blocked[i] == cell) cost += 2500f
            if (cost < bestCost) {
                bestCost = cost
                best = i
            }
        }
        result[cell] = best
        uses[best]++
        if (done % 64 == 0) onProgress(done)
    }
    return result
}
