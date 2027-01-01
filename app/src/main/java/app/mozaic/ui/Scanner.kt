package app.mozaic.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Size
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mozaic.logic.OcrLine
import app.mozaic.logic.nameCandidates
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/** Grey copy with the difference between ink and background stretched. */
private fun boost(source: Bitmap): Bitmap {
    val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val strength = 2.2f
    val shift = 128f * (1f - strength)
    val matrix = ColorMatrix().apply { setSaturation(0f) }
    matrix.postConcat(
        ColorMatrix(
            floatArrayOf(
                strength, 0f, 0f, 0f, shift,
                0f, strength, 0f, 0f, shift,
                0f, 0f, strength, 0f, shift,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    BitmapCanvas(out).drawBitmap(source, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
    return out
}

/** Reads each frame as it is and mirrored, so reversed writing is picked up too. */
private fun analyse(
    proxy: ImageProxy,
    recognizer: TextRecognizer,
    onLines: (List<OcrLine>, List<OcrLine>) -> Unit
) {
    val tasks = try {
        val raw = proxy.toBitmap()
        val turn = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, turn, true)
        val flip = Matrix().apply { preScale(-1f, 1f) }
        val mirrored = Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, flip, true)
        // A third and fourth pass with stronger contrast helps hazy, washed-out cameras.
        listOf(upright, mirrored, boost(upright), boost(mirrored)).map { recognizer.process(InputImage.fromBitmap(it, 0)) }
    } catch (e: Exception) {
        proxy.close()
        return
    } catch (e: OutOfMemoryError) {
        proxy.close()
        return
    }
    Tasks.whenAllComplete(tasks).addOnCompleteListener {
        proxy.close()
        val read = tasks.map { task ->
            if (!task.isSuccessful) emptyList<OcrLine>()
            else task.result.textBlocks.flatMap { it.lines }
                .map { OcrLine(it.text, it.boundingBox?.height() ?: 0) }
        }
        // Use the boosted picture only when the original showed no name.
        val plain = read[0].takeIf { nameCandidates(it).isNotEmpty() } ?: read[2]
        val reversed = read[1].takeIf { nameCandidates(it).isNotEmpty() } ?: read[3]
        onLines(plain, reversed)
    }
}

@Composable
fun Scanner(haptics: Boolean, onFound: (List<String>) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var allowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    var front by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val previewView = remember { PreviewView(context) }

    if (allowed) {
        NameReader(
            front = front,
            previewView = previewView,
            onRead = { seen = it },
            onError = { error = it },
            onFound = {
                if (haptics) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onFound(it)
            }
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xB0000000))
                .navigationBarsPadding().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                when {
                    !allowed -> "Camera access is needed to scan a name."
                    error != null -> error!!
                    seen.isEmpty() -> "Point at a written, printed or on-screen name"
                    else -> "Reading: $seen"
                },
                color = Color.White
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!allowed) Button(onClick = { ask.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                else Button(onClick = { front = !front }) { Text("Flip camera") }
                OutlinedButton(onClick = onClose) { Text("Close") }
            }
        }
    }
}

/** Reads names with the camera while it is in the composition. Frames are never stored. */
@Composable
fun NameReader(
    front: Boolean,
    previewView: PreviewView?,
    ignore: Set<String> = emptySet(),
    onRead: (String) -> Unit = {},
    onError: (String?) -> Unit = {},
    onText: (String) -> Unit = {},
    onFound: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val skip by rememberUpdatedState(ignore)
    val found by rememberUpdatedState(onFound)
    val text by rememberUpdatedState(onText)
    DisposableEffect(front) {
        val executor = Executors.newSingleThreadExecutor()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        val votes = LinkedHashMap<String, Int>()
        var started = 0L
        var quietUntil = 0L
        future.addListener({
            if (disposed) return@addListener
            try {
                val camera = future.get()
                provider = camera
                val size = ResolutionStrategy(
                    Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(size).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { proxy ->
                    analyse(proxy, recognizer) { plain, reversed ->
                        val now = SystemClock.elapsedRealtime()
                        if (disposed || now < quietUntil) return@analyse
                        val all = (plain + reversed).joinToString(" ") { it.text }
                        if (all.isNotBlank()) text(all)
                        val names = (nameCandidates(plain) + nameCandidates(reversed))
                            .filter { it.lowercase() !in skip }.distinct()
                        if (names.isNotEmpty()) {
                            onRead(names.first())
                            if (votes.isEmpty()) started = now
                            names.forEach { votes[it] = (votes[it] ?: 0) + 1 }
                        }
                        // Two matching frames are enough; otherwise decide after under a second.
                        val enough = votes.values.any { it >= 2 }
                        if (votes.isNotEmpty() && (enough || now - started > 700)) {
                            val best = votes.entries.sortedByDescending { it.value }.map { it.key }.take(6)
                            votes.clear()
                            quietUntil = now + 1500
                            found(best)
                        }
                    }
                }
                val selector =
                    if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                camera.unbindAll()
                if (previewView == null) {
                    camera.bindToLifecycle(owner, selector, analysis)
                } else {
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider(previewView.surfaceProvider)
                    camera.bindToLifecycle(owner, selector, preview, analysis)
                }
                onError(null)
            } catch (e: Exception) {
                onError("This camera could not be opened. Try the other one.")
            }
        }, main)
        onDispose {
            disposed = true
            provider?.unbindAll()
            executor.shutdown()
            recognizer.close()
        }
    }
}
