package app.mozaic.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.mozaic.MainViewModel
import app.mozaic.data.Photo
import app.mozaic.data.SAVED_ALBUM
import app.mozaic.data.decodeSampled
import app.mozaic.logic.placeIn
import app.mozaic.logic.spokenCandidates
import app.mozaic.logic.thingIn
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class MagicItem(val key: String, val photo: Photo?, val collage: Bitmap?)

/** Centre crop to the shape of the screen. */
private fun fillScreen(source: Bitmap, width: Int, height: Int): Bitmap {
    val ratio = width.toFloat() / height
    val w = minOf(source.width, (source.height * ratio).toInt())
    val h = minOf(source.height, (source.width / ratio).toInt())
    return Bitmap.createBitmap(source, (source.width - w) / 2, (source.height - h) / 2, w, h)
}

/**
 * Looks like a small album. Meanwhile the microphone listens for a name and builds the mosaic.
 * One vibration means the name was read; a second one means the reveal is ready.
 */
@Composable
fun Magic(vm: MainViewModel, onExit: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    var microphone by remember { mutableStateOf(granted()) }
    fun cameraGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    var camera by remember { mutableStateOf(cameraGranted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        microphone = granted()
        camera = cameraGranted()
    }
    LaunchedEffect(Unit) {
        ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
    }
    DisposableEffect(Unit) { onDispose { vm.clearMagic() } }

    var reading by remember { mutableStateOf(true) }
    var written by remember { mutableStateOf("") }
    fun seenCount(option: String): Int {
        val words = written.lowercase().split(Regex("\\W+")).filter { it.length >= 3 }.toSet()
        return option.lowercase().split(' ').count { it in words }
    }
    var confirmed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<List<String>?>(null) }
    var chosen by remember { mutableStateOf<MagicItem?>(null) }
    var hero by remember { mutableStateOf<Bitmap?>(null) }
    val mosaic = vm.magicMosaic

    // Six single photos with three collages mixed in.
    var album by remember { mutableStateOf<List<MagicItem>>(emptyList()) }
    LaunchedEffect(vm.photos, vm.magicPhotoId) {
        album = withContext(Dispatchers.IO) {
            val recent = vm.photos.filter { it.album != SAVED_ALBUM }
            val all = (recent.filter { it.id == vm.magicPhotoId } + recent).distinct()
            if (all.isEmpty()) return@withContext emptyList<MagicItem>()
            val singles = all.take(6).map { MagicItem("p${it.id}", it, null) }.toMutableList()
            val rest = all.drop(6).take(12).ifEmpty { all }
            listOf(1, 4, 6).forEachIndexed { n, position ->
                val group = List(4) { rest[(n * 4 + it) % rest.size] }
                val collage = makeCollage(context, group, n)
                singles.add(minOf(position, singles.size), MagicItem("c$n", null, collage))
            }
            singles
        }
    }

    // Second part: a long press on the picture starts listening and looking for the prediction.
    var predicting by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }

    // One short pulse: name read. Two: ready to zoom out. Three: saved to the site.
    fun buzz(pulses: Int) {
        if (!vm.haptics) return
        val pattern = LongArray(pulses * 2) { i -> if (i == 0) 0L else if (i % 2 == 1) 120L else 150L }
        @Suppress("DEPRECATION")
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    fun submit(names: List<String>) {
        if (confirmed) return
        if (!reading) {
            // Still checking the last thing heard: keep this so it need not be repeated.
            pending = names
            return
        }
        reading = false
        val onName = {
            confirmed = true
            buzz(1)
        }
        vm.magicCreate(names, onName) {
            reading = true
            val next = pending
            pending = null
            if (next != null) submit(next)
        }
    }

    // The back camera watches from the start of the trick. Nothing is recorded.
    if (camera) {
        NameReader(front = false, previewView = null, onText = { written = "$written $it".takeLast(600) }) {}
    }

    if (microphone && !confirmed) {
        NameListener { phrases ->
            val heard = spokenCandidates(phrases)
            if (heard.isNotEmpty()) submit(heard.sortedByDescending { seenCount(it) })
        }
    }

    // The second signal comes only once a picture is open and the reveal behind it is ready.
    val ready = mosaic != null && hero != null
    LaunchedEffect(ready) {
        if (ready) {
            delay(600)
            buzz(2)
        }
    }

    LaunchedEffect(chosen) {
        val item = chosen
        hero = when {
            item == null -> null
            item.collage != null -> fillScreen(item.collage, view.width, view.height)
            else -> withContext(Dispatchers.IO) {
                try {
                    fillScreen(decodeSampled(context, item.photo!!.uri, 1600), view.width, view.height)
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                }
            }
        }
    }

    fun finish(words: String) {
        if (sending) return
        sending = true
        val star = vm.magicMosaic?.title?.substringBefore(" (").orEmpty()
        val action = words.replaceFirstChar { it.uppercase() }
        vm.makePoster(star, action) { saved ->
            sending = false
            if (saved) {
                predicting = false
                if (vm.siteName.isNotEmpty() && vm.siteToken.isNotEmpty()) vm.publish(action) {}
                buzz(3)
            }
        }
    }

    if (predicting && !sending) {
        NameListener { phrases ->
            val options = phrases.map { it.trim() }.filter { it.length >= 3 }
            // The voice decides; the camera helps choose between its guesses.
            if (options.isNotEmpty()) finish(options.maxByOrNull { seenCount(it) }!!)
        }
    }
    // If nothing is heard, use a known place and item the camera has read.
    LaunchedEffect(predicting) {
        while (predicting) {
            delay(12_000)
            val place = placeIn(written)
            val thing = thingIn(written)
            if (predicting && place != null && thing != null) finish("${thing.second} in ${place.region}")
        }
    }

    BackHandler { if (chosen != null) chosen = null else onExit() }

    val picture = hero
    when {
        chosen == null -> Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Text("Album", Modifier.padding(16.dp), style = MaterialTheme.typography.headlineSmall)
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(album, key = { it.key }) { item ->
                    AsyncImage(
                        model = item.collage ?: item.photo?.uri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.aspectRatio(1f).clickable { chosen = item }
                    )
                }
            }
        }
        picture != null && mosaic != null -> Viewer(vm, mosaic, picture) {
            if (vm.photos.any { it.id == vm.myPhotoId }) {
                written = ""
                predicting = true
            } else {
                vm.message = "Open your photo and tap This is me"
            }
        }
        else -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (picture != null) {
                Image(
                    picture.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
