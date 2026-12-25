package com.snaptask.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.snaptask.app.ui.components.SnapOutlinedButton

internal val speechAttributes: AudioAttributes = AudioAttributes.Builder()
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .build()

internal class SpeechFocus(context: Context, onLoss: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttributes)
        .setOnAudioFocusChangeListener { if (it < 0) onLoss() }
        .build()
    private var held = false

    fun acquire(): Boolean {
        held = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    fun release() {
        if (held) runCatching { audio.abandonAudioFocusRequest(request) }
        held = false
    }
}

/** A screen-owned, on-demand engine. No text goes to the engine until its local voice is verified. */
internal class OfflineSpeech(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val focus = SpeechFocus(context) { stop() }
    private var generation = 0
    private var engine: TextToSpeech? = null
    var active by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun speak(text: String) {
        stop()
        error = null
        if (text.isBlank()) return
        active = true
        val token = generation
        try {
            val chunks = speechChunks(text, minOf(2_000, TextToSpeech.getMaxSpeechInputLength()))
            engine = TextToSpeech(context) { status ->
                // Some engines report failure synchronously from the constructor.
                main.post {
                    if (generation == token) {
                        main.removeCallbacks(initTimeout)
                        if (status != TextToSpeech.SUCCESS) fail() else prepare(token, chunks)
                    }
                }
            }
            main.postDelayed(initTimeout, 12_000)
        } catch (_: RuntimeException) {
            fail()
        }
    }

    private val initTimeout = Runnable { fail() }

    private fun prepare(token: Int, chunks: List<String>) {
        val tts = engine ?: return fail()
        try {
            val voices = tts.voices.orEmpty()
            val choice = offlineRussianVoice(voices.map {
                SpeechVoice(
                    it.name, it.locale.language, it.locale.country, it.quality, it.isNetworkConnectionRequired,
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty(),
                )
            }) ?: return fail()
            val voice = voices.first { it.name == choice.name }
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS) return fail()
            val current = tts.voice ?: return fail()
            if (current.name != choice.name || current.isNetworkConnectionRequired ||
                current.locale.language != "ru" || TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in current.features.orEmpty()
            ) return fail()
            tts.setAudioAttributes(speechAttributes)
            if (!focus.acquire()) return fail("Не удалось получить доступ к звуку.")
            val listener = object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    main.post {
                        if (token != generation) return@post
                        val next = (utteranceId?.toIntOrNull() ?: return@post) + 1
                        if (next < chunks.size) speakChunk(tts, chunks[next], next) else stop()
                    }
                }

                @Deprecated("Required by the platform")
                override fun onError(utteranceId: String?) {
                    main.post { if (token == generation) fail() }
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    main.post { if (token == generation) stop() }
                }
            }
            if (tts.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS) return fail()
            speakChunk(tts, chunks.first(), 0)
        } catch (_: RuntimeException) {
            fail()
        }
    }

    @Suppress("DEPRECATION")
    private fun speakChunk(tts: TextToSpeech, chunk: String, index: Int) {
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS, "true")
        }
        val result = runCatching { tts.speak(chunk, TextToSpeech.QUEUE_ADD, params, index.toString()) }
        if (result.getOrNull() != TextToSpeech.SUCCESS) fail()
    }

    private fun fail(message: String = "В настройках синтеза речи установите русский голос для работы без интернета.") {
        stop()
        error = message
    }

    fun stop() {
        generation++
        main.removeCallbacks(initTimeout)
        val previous = engine
        engine = null
        runCatching { previous?.stop() }
        runCatching { previous?.shutdown() }
        focus.release()
        active = false
    }
}

@Composable
internal fun rememberOfflineSpeech(): OfflineSpeech {
    val app = LocalContext.current.applicationContext
    val speaker = remember(app) { OfflineSpeech(app) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(speaker, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) speaker.stop()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            speaker.stop()
        }
    }
    return speaker
}

@Composable
internal fun ListenButton(
    text: String,
    speaker: OfflineSpeech = rememberOfflineSpeech(),
    autoPlay: Boolean = false,
    enabled: Boolean = true,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var played by rememberSaveable { mutableStateOf(false) }
    val latest by rememberUpdatedState(text)
    DisposableEffect(lifecycle, speaker, autoPlay) {
        fun playIfNeeded() {
            if (autoPlay && !played && latest.isNotBlank() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                played = true
                speaker.speak(latest)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) playIfNeeded()
        }
        lifecycle.addObserver(observer)
        // The text may arrive asynchronously after the screen is already RESUMED.
        playIfNeeded()
        onDispose { lifecycle.removeObserver(observer) }
    }
    SnapOutlinedButton(
        enabled = speaker.active || (enabled && text.isNotBlank()),
        onClick = { if (speaker.active) speaker.stop() else speaker.speak(text) },
    ) { Text(if (speaker.active) "Остановить чтение" else "Прослушать") }
    speaker.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}
