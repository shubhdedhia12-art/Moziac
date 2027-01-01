@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.mozaic.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import app.mozaic.MainViewModel
import app.mozaic.Progress
import app.mozaic.data.Photo
import app.mozaic.logic.spokenCandidates
import coil.compose.AsyncImage
import kotlin.math.roundToInt

@Composable
fun Gallery(vm: MainViewModel, onScan: () -> Unit, onMagic: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Photo?>(null) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }

    open?.let { photo ->
        BackHandler { open = null }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                model = photo.uri,
                contentDescription = "Photo",
                modifier = Modifier.fillMaxSize().clickable { open = null }
            )
            Column(
                Modifier.align(Alignment.BottomCenter).padding(48.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Button(onClick = { vm.chooseMagicPhoto(photo.id) }) { Text("Use for magic") }
                Button(onClick = { vm.chooseMyPhoto(photo.id) }) { Text("This is me") }
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // Long-press on the title is the secret way into magic mode.
                    Text("Mozaic", modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onMagic))
                },
                actions = {
                    IconButton(onClick = { vm.updateCacheSize(); settings = true }) {
                        Icon(Icons.Default.AccountCircle, "Profile and settings")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                val tabs = listOf(
                    "Photos" to Icons.Default.Photo,
                    "Collections" to Icons.Default.Collections,
                    "Search" to Icons.Default.Search
                )
                tabs.forEachIndexed { i, (name, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i; album = null },
                        icon = { Icon(icon, null) },
                        label = { Text(name) }
                    )
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onScan) { Icon(Icons.Default.CameraAlt, "Scan a name") }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            vm.indexing?.let { (done, total) ->
                if (total > 0) {
                    Text("Indexing $done of $total", Modifier.padding(horizontal = 16.dp))
                    LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                }
            }
            when (tab) {
                0 -> PhotoGrid(vm.photos) { open = it }
                1 -> {
                    val current = album
                    if (current == null) {
                        val albums = remember(vm.photos) { vm.photos.groupBy { it.album }.toList() }
                        LazyColumn {
                            items(albums, key = { it.first }) { (name, list) ->
                                ListItem(
                                    headlineContent = { Text(name) },
                                    supportingContent = { Text("${list.size} photos") },
                                    leadingContent = {
                                        AsyncImage(
                                            model = list.first().uri,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth(0.18f).aspectRatio(1f)
                                        )
                                    },
                                    modifier = Modifier.clickable { album = name }
                                )
                            }
                        }
                    } else {
                        BackHandler { album = null }
                        Text(current, Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                        PhotoGrid(vm.photos.filter { it.album == current }) { open = it }
                    }
                }
                else -> SearchTab(vm)
            }
        }
    }

    if (settings) {
        ModalBottomSheet(onDismissRequest = { settings = false }) { SettingsContent(vm) }
    }
}

@Composable
private fun PhotoGrid(photos: List<Photo>, onOpen: (Photo) -> Unit) {
    if (photos.isEmpty()) {
        Text("No photos yet.", Modifier.padding(24.dp))
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(photos, key = { it.id }) { photo ->
            AsyncImage(
                model = photo.uri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.aspectRatio(1f).clickable { onOpen(photo) }
            )
        }
    }
}

@Composable
private fun SearchTab(vm: MainViewModel) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    fun go(name: String) {
        if (name.isNotBlank()) vm.create(listOf(name.trim()))
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let {
                query = it
                go(it)
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Celebrity name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { go(query) }),
            trailingIcon = {
                IconButton(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    try {
                        voice.launch(intent)
                    } catch (e: android.content.ActivityNotFoundException) {
                        vm.message = "Voice input is not available on this phone"
                    }
                }) { Icon(Icons.Default.Mic, "Speak a name") }
            },
            modifier = Modifier.fillMaxWidth()
        )
        Button(onClick = { go(query) }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Create mosaic") }
        LazyColumn {
            items(vm.recent) { name ->
                ListItem(headlineContent = { Text(name) }, modifier = Modifier.clickable { go(name) })
            }
        }
    }
}

@Composable
private fun SettingsContent(vm: MainViewModel) {
    val context = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("Settings", style = MaterialTheme.typography.titleLarge)
        Text("Grid density: ${vm.density} tiles across")
        Slider(
            value = vm.density.toFloat(),
            onValueChange = { vm.changeDensity(it.roundToInt()) },
            valueRange = 30f..100f
        )
        Text("Portrait overlay: ${(vm.overlay * 100).roundToInt()}%")
        Slider(value = vm.overlay, onValueChange = vm::changeOverlay, valueRange = 0f..0.6f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Haptic feedback", Modifier.weight(1f))
            Switch(checked = vm.haptics, onCheckedChange = vm::changeHaptics)
        }
        VoiceTest()
        OutlinedTextField(
            value = vm.siteName,
            onValueChange = { vm.changeSite(it, vm.siteToken) },
            label = { Text("Site name (before .github.io)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = vm.siteToken,
            onValueChange = { vm.changeSite(vm.siteName, it) },
            label = { Text("GitHub token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(onClick = vm::testSite) { Text("Test site") }
        Text("Cache: " + Formatter.formatShortFileSize(context, vm.cacheBytes), Modifier.padding(vertical = 12.dp))
        OutlinedButton(onClick = vm::clearMosaics) { Text("Clear generated mosaic cache") }
        OutlinedButton(onClick = { vm.refresh(rebuild = true) }) { Text("Re-index photographs") }
    }
}

@Composable
fun ProgressOverlay(progress: Progress, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    Box(
        // The empty click stops touches from reaching the screen underneath.
        Modifier.fillMaxSize().background(Color(0xE6101014)).clickable(onClick = {}),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(progress = { progress.fraction })
            Text(progress.label, Modifier.padding(16.dp), color = Color.White)
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

/** Shows what the phone hears, for rehearsing outside magic mode. */
@Composable
private fun VoiceTest() {
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("Say a name") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { testing = it }
    OutlinedButton(onClick = {
        if (testing) testing = false else ask.launch(android.Manifest.permission.RECORD_AUDIO)
    }) { Text(if (testing) "Stop voice test" else "Test voice") }
    if (testing) {
        NameListener { phrases ->
            if (phrases.isNotEmpty()) {
                val name = spokenCandidates(phrases).firstOrNull() ?: "none"
                result = "Heard: ${phrases.first()}\nName picked: $name"
            }
        }
        Text(result)
    }
}
