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
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.mozaic.MainViewModel
import app.mozaic.data.Photo
import app.mozaic.data.SAVED_ALBUM
import app.mozaic.data.centerSquare
import app.mozaic.data.decodeSampled
import app.mozaic.logic.spokenCandidates
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class MagicItem(val key: String, val photo: Photo?, val collage: Bitmap?)

/**
 * Looks like a small album. Meanwhile the microphone listens for a name and builds the mosaic.
 * One vibration means the name was read; a second one means the reveal is ready.
 */
@Composable
fun Magic(vm: MainViewModel, onExit: () -> Unit) {
    val context = LocalContext.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    var microphone by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { microphone = it }
    LaunchedEffect(Unit) { if (!microphone) ask.launch(Manifest.permission.RECORD_AUDIO) }
    DisposableEffect(Unit) { onDispose { vm.clearMagic() } }

    var reading by remember { mutableStateOf(true) }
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

    // One short pulse: name read. Two pulses: ready to zoom out.
    fun buzz(pulses: Int) {
        if (!vm.haptics) return
        val pattern = if (pulses == 1) longArrayOf(0, 120) else longArrayOf(0, 120, 150, 120)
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

    if (microphone && !confirmed) {
        NameListener { phrases ->
            val heard = spokenCandidates(phrases)
            if (heard.isNotEmpty()) submit(heard)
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
            item.collage != null -> item.collage
            else -> withContext(Dispatchers.IO) {
                try {
                    centerSquare(decodeSampled(context, item.photo!!.uri, 1080), 1080)
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                }
            }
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
        picture != null && mosaic != null -> Viewer(vm, mosaic, picture)
        else -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (picture != null) {
                Image(
                    picture.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                )
            }
        }
    }
}
