package app.mozaic.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

@OptIn(ExperimentalGetImage::class)
private fun analyse(proxy: ImageProxy, recognizer: TextRecognizer, onLines: (List<OcrLine>) -> Unit) {
    val media = proxy.image
    if (media == null) {
        proxy.close()
        return
    }
    val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
    recognizer.process(image)
        .addOnSuccessListener { text ->
            onLines(text.textBlocks.flatMap { it.lines }.map { OcrLine(it.text, it.boundingBox?.height() ?: 0) })
        }
        .addOnCompleteListener { proxy.close() }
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
    onFound: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(front) {
        val executor = Executors.newSingleThreadExecutor()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        var last = ""
        var hits = 0
        var fired = false
        future.addListener({
            if (disposed) return@addListener
            try {
                val camera = future.get()
                provider = camera
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { proxy ->
                    analyse(proxy, recognizer) { lines ->
                        val names = nameCandidates(lines).filter { it.lowercase() !in ignore }
                        val top = names.firstOrNull().orEmpty()
                        if (!disposed && !fired) {
                            onRead(top)
                            hits = if (top.isNotEmpty() && top.equals(last, ignoreCase = true)) hits + 1 else 0
                            last = top
                            // Three identical readings in a row avoids acting on a half-read word.
                            if (hits >= 2) {
                                fired = true
                                onFound(names)
                            }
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
