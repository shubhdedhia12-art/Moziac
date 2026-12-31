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
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Looks like a small album. Meanwhile the camera quietly reads a name and builds the mosaic.
 * One vibration means the name was read; a second one means the reveal is ready.
 */
@Composable
fun Magic(vm: MainViewModel, onExit: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    DisposableEffect(Unit) { onDispose { vm.clearMagic() } }

    var reading by remember { mutableStateOf(true) }
    var rejected by remember { mutableStateOf(emptySet<String>()) }
    var chosen by remember { mutableStateOf(vm.photos.firstOrNull { it.id == vm.magicPhotoId }) }
    var hero by remember { mutableStateOf<Bitmap?>(null) }
    val mosaic = vm.magicMosaic
    val album = remember(vm.photos, vm.magicPhotoId) {
        val recent = vm.photos.filter { it.album != SAVED_ALBUM }
        (recent.filter { it.id == vm.magicPhotoId } + recent).distinct().take(9)
    }

    // One short pulse: name read. Two pulses: ready to zoom out.
    fun buzz(pulses: Int) {
        if (!vm.haptics) return
        val pattern = if (pulses == 1) longArrayOf(0, 120) else longArrayOf(0, 120, 150, 120)
        @Suppress("DEPRECATION")
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    if (allowed && reading) {
        NameReader(front = vm.magicFront, previewView = null, ignore = rejected) { names ->
            reading = false
            buzz(1)
            vm.magicCreate(names) { bad ->
                if (bad != null) rejected = rejected + bad.lowercase()
                reading = true
            }
        }
    }

    LaunchedEffect(mosaic) { if (mosaic != null) buzz(2) }

    LaunchedEffect(chosen) {
        val photo = chosen
        hero = if (photo == null) null else withContext(Dispatchers.IO) {
            try {
                centerSquare(decodeSampled(context, photo.uri, 1080), 1080)
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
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
                items(album, key = { it.id }) { photo ->
                    AsyncImage(
                        model = photo.uri,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.aspectRatio(1f).clickable { chosen = photo }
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
