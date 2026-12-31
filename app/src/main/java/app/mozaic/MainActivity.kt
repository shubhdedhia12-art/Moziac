package app.mozaic

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.mozaic.ui.Gallery
import app.mozaic.ui.Magic
import app.mozaic.ui.ProgressOverlay
import app.mozaic.ui.Scanner
import app.mozaic.ui.Viewer

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFFF7A59),
                    secondary = Color(0xFF4CC9B0),
                    background = Color(0xFF101014),
                    surface = Color(0xFF101014)
                )
            ) {
                Surface(Modifier.fillMaxSize()) { Root(vm) }
            }
        }
    }
}

private fun photoPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
    )
}

private fun hasPhotos(context: Context) = photoPermissions().any {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun Root(vm: MainViewModel) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasPhotos(context)) }
    var scanning by remember { mutableStateOf(false) }
    var magic by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasPhotos(context)
        if (granted) vm.refresh()
    }

    // Also picks up permission changes made in system settings and newly taken photos.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = hasPhotos(context)
        if (granted && vm.indexing == null) vm.refresh()
    }

    LaunchedEffect(vm.message) {
        vm.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.message = null
        }
    }

    if (!granted) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Mozaic", style = MaterialTheme.typography.displaySmall)
            Text(
                "Mozaic builds portraits out of your own photos. They are processed on this phone " +
                    "and never uploaded. Only the name you look up is sent to Wikipedia.",
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 24.dp)
            )
            Button(onClick = { ask.launch(photoPermissions()) }) { Text("Allow photo access") }
            TextButton(onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    )
                )
            }) { Text("Open app settings") }
        }
        return
    }

    val mosaic = vm.mosaic
    when {
        magic -> Magic(vm, onExit = { magic = false })
        scanning -> {
            BackHandler { scanning = false }
            Scanner(
                haptics = vm.haptics,
                onFound = { scanning = false; vm.create(it) },
                onClose = { scanning = false }
            )
        }
        mosaic != null -> {
            BackHandler { vm.mosaic = null }
            Viewer(vm, mosaic)
        }
        else -> Gallery(
            vm,
            onScan = { vm.cancel(); scanning = true },
            onMagic = { vm.cancel(); magic = true }
        )
    }
    vm.progress?.let { ProgressOverlay(it, onCancel = vm::cancel) }
}
