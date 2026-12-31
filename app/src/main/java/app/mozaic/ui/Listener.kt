package app.mozaic.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/** Listens for as long as it is in the composition. The app keeps no audio. */
@Composable
fun NameListener(onHeard: (List<String>) -> Unit) {
    val context = LocalContext.current
    val heard by rememberUpdatedState(onHeard)
    DisposableEffect(Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return@DisposableEffect onDispose {}
        val handler = Handler(Looper.getMainLooper())
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        // Silences the recogniser's start beep on most phones; restored on the way out.
        val wasMuted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
        if (!wasMuted) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        // Indian English writes names in English letters, whatever language surrounds them.
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        var disposed = false
        var recognizer: SpeechRecognizer? = null
        var partial = emptyList<String>()
        // A fresh recogniser each time avoids the "busy" state some phones get stuck in.
        fun listen(wait: Long) {
            handler.postDelayed({
                if (disposed) return@postDelayed
                recognizer?.destroy()
                partial = emptyList()
                val next = SpeechRecognizer.createSpeechRecognizer(context)
                recognizer = next
                next.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                if (disposed) return
                val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                heard(words.ifEmpty { partial })
                listen(100)
            }

            override fun onError(error: Int) {
                if (disposed || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) return
                // Words already picked up are still used if the session ends badly.
                if (partial.isNotEmpty()) heard(partial)
                listen(250)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val words = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (words.any { it.isNotBlank() }) partial = words
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                next.startListening(intent)
            }, wait)
        }
        listen(0)
        onDispose {
            disposed = true
            handler.removeCallbacksAndMessages(null)
            recognizer?.destroy()
            if (!wasMuted) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        }
    }
}
