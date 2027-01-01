package app.mozaic

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.mozaic.data.Db
import app.mozaic.data.Mosaic
import app.mozaic.data.Person
import app.mozaic.data.Photo
import app.mozaic.data.buildMosaic
import app.mozaic.data.findPeople
import app.mozaic.data.indexPhotos
import app.mozaic.data.mosaicDir
import app.mozaic.data.queryPhotos
import app.mozaic.data.savePoster
import app.mozaic.data.saveToGallery
import app.mozaic.data.sendPrediction
import app.mozaic.logic.looksLike
import app.mozaic.logic.titleMatches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Progress(val label: String, val fraction: Float)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val context: Context get() = getApplication<Application>()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var photos by mutableStateOf<List<Photo>>(emptyList())
        private set
    var indexing by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var progress by mutableStateOf<Progress?>(null)
        private set
    var mosaic by mutableStateOf<Mosaic?>(null)
    var alternatives by mutableStateOf<List<Person>>(emptyList())
        private set
    var message by mutableStateOf<String?>(null)
    var recent by mutableStateOf(prefs.getString("recent", "")!!.split('\n').filter { it.isNotBlank() })
        private set
    var cacheBytes by mutableStateOf(0L)
        private set

    var density by mutableIntStateOf(prefs.getInt("density", 60))
        private set
    var overlay by mutableFloatStateOf(prefs.getFloat("overlay", 0.25f))
        private set
    var haptics by mutableStateOf(prefs.getBoolean("haptics", true))
        private set

    var magicMosaic by mutableStateOf<Mosaic?>(null)
        private set
    private var magicJob: Job? = null

    var myPhotoId by mutableStateOf(prefs.getLong("myPhoto", -1L))
        private set

    fun chooseMyPhoto(id: Long) {
        myPhotoId = id
        prefs.edit().putLong("myPhoto", id).apply()
        message = "This photo will be on your prediction page"
    }

    fun makePoster(star: String, action: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val done = try {
                val photo = photos.first { it.id == myPhotoId }
                savePoster(context, photo.uri, star, action)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            } catch (e: OutOfMemoryError) {
                false
            }
            onDone(done)
        }
    }

    var siteName by mutableStateOf(prefs.getString("siteName", "")!!)
        private set
    var siteToken by mutableStateOf(prefs.getString("siteToken", "")!!)
        private set

    fun changeSite(name: String, token: String) {
        siteName = name.trim()
        siteToken = token.trim()
        prefs.edit().putString("siteName", siteName).putString("siteToken", siteToken).apply()
    }

    fun testSite() {
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) { sendPrediction(siteName, siteToken, "Test from my phone") }
                "Sent. Open your site to check."
            } catch (e: Exception) {
                e.message ?: "Could not send"
            }
        }
    }

    /** Retries on a weak connection. [onDone] gets false when the words could not be saved. */
    fun publish(text: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            var sent = false
            var attempt = 0
            while (!sent && attempt++ < 3) {
                try {
                    withContext(Dispatchers.IO) { sendPrediction(siteName, siteToken, text) }
                    sent = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    delay(1500)
                }
            }
            onDone(sent)
        }
    }

    var magicPhotoId by mutableStateOf(prefs.getLong("magicPhoto", -1L))
        private set

    fun chooseMagicPhoto(id: Long) {
        magicPhotoId = id
        prefs.edit().putLong("magicPhoto", id).apply()
        message = "This photo will be first in the magic album"
    }


    /** Builds silently: no progress screen, no messages and no search history. */
    fun magicCreate(names: List<String>, onName: () -> Unit, onFail: () -> Unit) {
        magicJob?.cancel()
        magicJob = viewModelScope.launch {
            // The name is said only once, so a weak connection is retried with the same words.
            repeat(4) { attempt ->
                try {
                    var people: List<Person> = emptyList()
                    for (name in names) {
                        people = findPeople(name).filter {
                            titleMatches(name, it.title) || looksLike(name, it.title)
                        }
                        if (people.isNotEmpty()) break
                    }
                    if (people.isEmpty()) {
                        onFail()
                        return@launch
                    }
                    onName() // Confirmed as a real person with a portrait.
                    indexJob?.join()
                    magicMosaic = buildMosaic(context, people.first(), density) { _, _ -> }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: java.io.IOException) {
                    delay(1500L * (attempt + 1))
                } catch (e: Exception) {
                    onFail()
                    return@launch
                } catch (e: OutOfMemoryError) {
                    onFail()
                    return@launch
                }
            }
            onFail()
        }
    }

    fun clearMagic() {
        magicJob?.cancel()
        magicMosaic = null
    }

    private var indexJob: Job? = null
    private var mosaicJob: Job? = null

    fun changeDensity(value: Int) {
        density = value
        prefs.edit().putInt("density", value).apply()
    }

    fun changeOverlay(value: Float) {
        overlay = value
        prefs.edit().putFloat("overlay", value).apply()
    }

    fun changeHaptics(value: Boolean) {
        haptics = value
        prefs.edit().putBoolean("haptics", value).apply()
    }

    fun refresh(rebuild: Boolean = false) {
        val previous = indexJob
        indexJob = viewModelScope.launch {
            previous?.cancelAndJoin()
            try {
                if (rebuild) withContext(Dispatchers.IO) {
                    Db.get(context).photos().clear()
                    File(context.filesDir, "thumbs").deleteRecursively()
                }
                photos = withContext(Dispatchers.IO) { queryPhotos(context) }
                indexPhotos(context) { done, total -> indexing = done to total }
                updateCacheSize()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Could not read your photos: ${e.message}"
            } finally {
                indexing = null
            }
        }
    }

    /** The one entry point for search, camera and voice. Tries each candidate name in turn. */
    fun create(names: List<String>) {
        mosaicJob?.cancel()
        mosaicJob = viewModelScope.launch {
            try {
                mosaic = null
                progress = Progress("Finding the person", 0f)
                var people: List<Person> = emptyList()
                for (name in names) {
                    people = findPeople(name)
                    if (people.isNotEmpty()) break
                }
                if (people.isEmpty()) {
                    message = "No portrait found for \"${names.firstOrNull().orEmpty()}\""
                    progress = null
                    return@launch
                }
                alternatives = people.take(4)
                generate(people.first())
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                message = "Network problem. Check your internet connection."
                progress = null
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong"
                progress = null
            } catch (e: OutOfMemoryError) {
                message = "Not enough memory. Lower the grid density."
                progress = null
            }
        }
    }

    fun choose(person: Person) {
        mosaicJob?.cancel()
        mosaicJob = viewModelScope.launch {
            try {
                mosaic = null
                generate(person)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong"
                progress = null
            }
        }
    }

    private suspend fun generate(person: Person) {
        progress = Progress("Reading your photos", 0f)
        indexJob?.join()
        mosaic = buildMosaic(context, person, density) { label, f -> progress = Progress(label, f) }
        progress = null
        recent = (listOf(person.title) + recent).distinct().take(12)
        prefs.edit().putString("recent", recent.joinToString("\n")).apply()
        updateCacheSize()
    }

    fun cancel() {
        mosaicJob?.cancel()
        progress = null
    }

    fun save() {
        val current = mosaic ?: return
        viewModelScope.launch {
            message = try {
                saveToGallery(context, current, overlay)
                refresh()
                "Saved to Pictures/Diary"
            } catch (e: Exception) {
                "Save failed: ${e.message}"
            }
        }
    }

    fun updateCacheSize() {
        viewModelScope.launch {
            cacheBytes = withContext(Dispatchers.IO) {
                listOf(mosaicDir(context), File(context.filesDir, "thumbs"))
                    .sumOf { dir -> dir.walk().filter { it.isFile }.sumOf { it.length() } }
            }
        }
    }

    fun clearMosaics() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { mosaicDir(context).listFiles()?.forEach { it.delete() } }
            recent = emptyList()
            prefs.edit().remove("recent").apply()
            updateCacheSize()
            message = "Mosaic cache cleared"
        }
    }
}
