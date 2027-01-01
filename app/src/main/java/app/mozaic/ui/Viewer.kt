package app.mozaic.ui

import android.graphics.Bitmap
import android.util.LruCache
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.mozaic.MainViewModel
import app.mozaic.data.Mosaic
import app.mozaic.data.Photo
import app.mozaic.data.centerSquare
import app.mozaic.data.decodeSampled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt

private const val HI = 384

/** Where the mosaic sits on screen. */
private data class View2D(val scale: Float, val offset: Offset)

@Composable
fun Viewer(vm: MainViewModel, mosaic: Mosaic, hero: Bitmap? = null, onHold: () -> Unit = {}) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    // With a hero photo the view opens on one tile that fills the screen width.
    val heroX = mosaic.cols / 2
    val heroY = mosaic.rows / 2
    var size by remember(mosaic) {
        mutableStateOf(if (hero == null) IntSize.Zero else IntSize(view.width, view.height))
    }
    val startZoom = remember(mosaic) {
        if (hero == null) 1f
        else view.width / minOf(view.width.toFloat() / mosaic.cols, view.height.toFloat() / mosaic.rows)
    }
    var zoom by remember(mosaic) { mutableFloatStateOf(startZoom) }
    var pan by remember(mosaic) {
        mutableStateOf(
            if (hero == null) Offset.Zero
            else Offset(
                view.width * (mosaic.cols / 2f - heroX - 0.5f),
                view.width * (mosaic.rows / 2f - heroY - 0.5f)
            )
        )
    }
    var loaded by remember(mosaic) { mutableIntStateOf(0) }
    val cache = remember(mosaic) {
        object : LruCache<Long, Bitmap>(48 * 1024 * 1024) {
            override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
        }
    }
    val atlas = remember(mosaic) { mosaic.atlas.asImageBitmap() }
    val portrait = remember(mosaic) { mosaic.portrait.asImageBitmap() }

    // Fit the whole picture on screen at zoom 1; zoom 40 and more makes single photos fill it.
    fun fit(): Float =
        if (size == IntSize.Zero) 1f
        else minOf(size.width.toFloat() / mosaic.cols, size.height.toFloat() / mosaic.rows)

    fun layout(): View2D {
        val tile = fit() * zoom
        return View2D(
            tile,
            Offset(
                (size.width - tile * mosaic.cols) / 2f + pan.x,
                (size.height - tile * mosaic.rows) / 2f + pan.y
            )
        )
    }

    fun clamp(p: Offset, z: Float): Offset {
        val mx = maxOf(0f, (fit() * z * mosaic.cols - size.width) / 2f)
        val my = maxOf(0f, (fit() * z * mosaic.rows - size.height) / 2f)
        return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
    }

    val maxZoom = maxOf(mosaic.cols * 1.2f, startZoom)

    fun visibleCells(v: View2D): List<Int> {
        val x0 = floor(-v.offset.x / v.scale).toInt().coerceAtLeast(0)
        val y0 = floor(-v.offset.y / v.scale).toInt().coerceAtLeast(0)
        val x1 = floor((size.width - v.offset.x) / v.scale).toInt().coerceAtMost(mosaic.cols - 1)
        val y1 = floor((size.height - v.offset.y) / v.scale).toInt().coerceAtMost(mosaic.rows - 1)
        val out = ArrayList<Int>()
        for (y in y0..y1) for (x in x0..x1) out.add(y * mosaic.cols + x)
        return out
    }

    // Loads sharp versions of the visible photos once tiles are large enough to show the detail.
    LaunchedEffect(mosaic, size) {
        snapshotFlow { layout() }.collectLatest { v ->
            if (size == IntSize.Zero || v.scale < mosaic.cellPx * 1.5f) return@collectLatest
            delay(120)
            val wanted = visibleCells(v).map { mosaic.ids[it] }.distinct().take(80)
            for (id in wanted) {
                ensureActive()
                if (cache.get(id) != null) continue
                val bitmap = withContext(Dispatchers.IO) {
                    try {
                        centerSquare(decodeSampled(context, Photo(id, 0, "").uri, HI), HI)
                    } catch (e: Exception) {
                        null
                    } catch (e: OutOfMemoryError) {
                        null
                    }
                }
                if (bitmap != null) {
                    cache.put(id, bitmap)
                    loaded++
                }
            }
        }
    }

    // "Magic" reveal: start deep inside one photo, then pull back until the face appears.
    fun reveal() {
        scope.launch {
            val start = mosaic.cols / 2f
            val progress = Animatable(1f)
            pan = Offset.Zero
            zoom = start
            delay(600)
            progress.animateTo(0f, tween(3500)) {
                // Exponential zoom looks like a constant speed to the eye.
                zoom = Math.pow(start.toDouble(), value.toDouble()).toFloat()
            }
            if (vm.haptics) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(
            Modifier.fillMaxSize().clipToBounds()
                .onSizeChanged { size = it }
                .pointerInput(mosaic) {
                    detectTransformGestures { centroid, move, gestureZoom, _ ->
                        val next = (zoom * gestureZoom).coerceIn(1f, maxZoom)
                        val k = next / zoom
                        val centre = Offset(this.size.width / 2f, this.size.height / 2f)
                        // Keeps the point between the fingers still while zooming.
                        val p = (pan - (centroid - centre)) * k + (centroid - centre) + move
                        zoom = next
                        pan = clamp(p, next)
                    }
                }
                .pointerInput(mosaic) {
                    detectTapGestures(onLongPress = { onHold() }, onDoubleTap = {
                        scope.launch {
                            val from = zoom
                            val to = if (zoom < 2f) 8f else 1f
                            val startPan = pan
                            Animatable(0f).animateTo(1f, tween(700)) {
                                zoom = from + (to - from) * value
                                pan = clamp(startPan * (1f - value), zoom)
                            }
                        }
                    })
                }
        ) {
            val v = layout()
            val width = (v.scale * mosaic.cols).roundToInt()
            val height = (v.scale * mosaic.rows).roundToInt()
            val origin = IntOffset(v.offset.x.roundToInt(), v.offset.y.roundToInt())
            drawImage(atlas, dstOffset = origin, dstSize = IntSize(width, height), filterQuality = FilterQuality.Medium)

            if (loaded >= 0 && v.scale >= mosaic.cellPx * 1.5f) {
                for (cell in visibleCells(v)) {
                    val sharp = cache.get(mosaic.ids[cell]) ?: continue
                    val left = (v.offset.x + (cell % mosaic.cols) * v.scale).roundToInt()
                    val top = (v.offset.y + (cell / mosaic.cols) * v.scale).roundToInt()
                    val side = v.scale.roundToInt() + 1
                    drawImage(sharp.asImageBitmap(), dstOffset = IntOffset(left, top), dstSize = IntSize(side, side))
                }
            }

            if (hero != null) {
                val side = v.scale.roundToInt() + 1
                val left = v.offset.x + heroX * v.scale
                // Fills the whole screen at first and closes into a square tile while zooming out.
                val grow = ((v.scale / this.size.width - 0.4f) / 0.6f).coerceIn(0f, 1f)
                val tall = side + maxOf(0f, this.size.height - side) * grow
                val top = v.offset.y + (heroY + 0.5f) * v.scale - tall / 2f
                val srcW = minOf(hero.width, (hero.height * side / tall).toInt()).coerceAtLeast(1)
                val srcH = minOf(hero.height, (hero.width * tall / side).toInt()).coerceAtLeast(1)
                drawImage(
                    hero.asImageBitmap(),
                    srcOffset = IntOffset((hero.width - srcW) / 2, (hero.height - srcH) / 2),
                    srcSize = IntSize(srcW, srcH),
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(side, tall.roundToInt())
                )
                // Hides the neighbours at first, so it looks like an ordinary open photo.
                val hide = ((v.scale / this.size.width - 0.5f) / 0.4f).coerceIn(0f, 1f)
                if (hide > 0f) {
                    val w = this.size.width
                    val h = this.size.height
                    val right = left + side
                    val bottom = top + tall
                    fun cover(x: Float, y: Float, width: Float, height: Float) {
                        if (width > 0f && height > 0f) {
                            drawRect(Color.Black, Offset(x, y), Size(width, height), alpha = hide)
                        }
                    }
                    cover(0f, 0f, w, top)
                    cover(0f, bottom, w, h - bottom)
                    cover(0f, top, left, tall)
                    cover(right, top, w - right, tall)
                }
            }

            // The overlay fades away as you zoom in, so close-up photos look untouched.
            val alpha = vm.overlay * (1f - (zoom - 1f) / 5f).coerceIn(0f, 1f)
            if (alpha > 0f) {
                drawImage(portrait, dstOffset = origin, dstSize = IntSize(width, height), alpha = alpha)
            }
        }

        if (hero == null) {
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(8.dp)) {
            // Other people with a similar name, in case the first match was wrong.
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.alternatives.filter { it.title != mosaic.title }.forEach {
                    AssistChip(onClick = { vm.choose(it) }, label = { Text(it.title, color = Color.White) })
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000))
                .navigationBarsPadding().padding(horizontal = 16.dp)
        ) {
            Slider(value = vm.overlay, onValueChange = vm::changeOverlay, valueRange = 0f..0.6f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { reveal() }) { Text("Reveal") }
                TextButton(onClick = { vm.save() }) { Text("Save") }
                TextButton(onClick = { vm.mosaic = null }) { Text("Close") }
            }
        }
        }
    }
}
