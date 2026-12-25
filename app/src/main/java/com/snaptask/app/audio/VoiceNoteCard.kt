package com.snaptask.app.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.snaptask.app.ui.components.SnapOutlinedButton
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay

private const val MAX_SECONDS = 300L

/** Owns only the in-progress file. Replacing or unlinking a saved file is an editor transaction. */
internal class VoiceSession(
    private val context: Context,
    private val saved: (String?) -> Unit,
) {
    private var recorder: MediaRecorder? = null
    private var output: File? = null
    private var player: MediaPlayer? = null
    private val focus = SpeechFocus(context) { stopPlayback() }
    var started by mutableStateOf<Long?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    @Suppress("DEPRECATION")
    fun record() {
        if (recorder != null) return
        stopPlayback()
        error = null
        try {
            val directory = File(context.filesDir, VOICE_DIRECTORY)
            check(directory.isDirectory || directory.mkdirs())
            val file = File(directory, "${UUID.randomUUID()}.m4a")
            output = file
            val mic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            recorder = mic
            mic.setAudioSource(MediaRecorder.AudioSource.MIC)
            mic.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mic.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mic.setAudioChannels(1)
            mic.setAudioSamplingRate(44_100)
            mic.setAudioEncodingBitRate(64_000)
            mic.setOutputFile(file)
            // Hardware limit even if the screen's coroutine stops ticking.
            mic.setMaxDuration(((MAX_SECONDS + 1) * 1_000).toInt())
            mic.setOnInfoListener { source, code, _ ->
                if (source === recorder && code == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finish()
            }
            mic.setOnErrorListener { source, _, _ ->
                if (source === recorder) {
                    finish(keep = false)
                    error = "Запись прервана. Проверьте микрофон и свободное место."
                }
            }
            mic.prepare()
            mic.start()
            started = SystemClock.elapsedRealtime()
        } catch (_: Exception) {
            finish(keep = false)
            error = "Не удалось начать запись. Проверьте разрешение и доступность микрофона."
        }
    }

    fun finish(keep: Boolean = true): Boolean {
        val mic = recorder
        val file = output ?: return true
        val recording = started != null
        started = null
        output = null
        recorder = null
        val stopped = recording && mic != null && runCatching { mic.stop() }.isSuccess
        runCatching { mic?.release() }
        if (keep && stopped && file.length() > 0) {
            saved(file.absolutePath)
            return true
        } else {
            file.delete()
            if (keep) error = "Не удалось сохранить запись. Попробуйте говорить чуть дольше."
            return !keep
        }
    }

    fun remove() {
        stopPlayback()
        error = null
        saved(null)
    }

    fun play(path: String) {
        stopPlayback()
        error = null
        try {
            val file = checkNotNull(localVoiceFile(context.filesDir, path))
            check(focus.acquire())
            val audio = MediaPlayer()
            player = audio
            playing = true
            audio.setAudioAttributes(speechAttributes)
            audio.setDataSource(file.absolutePath)
            audio.setOnPreparedListener {
                if (player === it && runCatching { it.start() }.isFailure) playbackFailed()
            }
            audio.setOnCompletionListener { if (player === it) stopPlayback() }
            audio.setOnErrorListener { source, _, _ ->
                if (player === source) playbackFailed()
                true
            }
            audio.prepareAsync()
        } catch (_: Exception) {
            playbackFailed()
        }
    }

    private fun playbackFailed() {
        stopPlayback()
        error = "Не удалось воспроизвести голосовую заметку."
    }

    fun stopPlayback() {
        val audio = player
        player = null
        playing = false
        runCatching { audio?.release() }
        focus.release()
    }
}

@Composable
internal fun rememberVoiceSession(onChange: (String?) -> Unit): VoiceSession {
    val context = LocalContext.current.applicationContext
    val update by rememberUpdatedState(onChange)
    return remember(context) { VoiceSession(context) { update(it) } }
}

@Composable
internal fun VoiceNoteCard(text: String, voicePath: String?, session: VoiceSession, enabled: Boolean) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val speaker = rememberOfflineSpeech()
    var permissionPending by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (permissionPending && allowed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            session.record()
        } else if (!allowed) {
            session.error = "Разрешите доступ к микрофону в настройках приложения, чтобы записать заметку."
        }
        permissionPending = false
    }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                permissionPending = false
                session.stopPlayback()
                session.finish()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.stopPlayback()
            session.finish()
        }
    }
    LaunchedEffect(voicePath) { session.stopPlayback() }
    val start = session.started
    var seconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(start) {
        seconds = 0L
        if (start != null) {
            while (session.started == start) {
                seconds = (SystemClock.elapsedRealtime() - start) / 1000L
                if (seconds >= MAX_SECONDS) {
                    session.finish()
                    break
                }
                delay(250L)
            }
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Голосовая заметка", style = MaterialTheme.typography.titleMedium)
            if (start != null) {
                Text("Идёт запись · %d:%02d / 5:00".format(Locale.ROOT, seconds / 60, seconds % 60))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SnapOutlinedButton(onClick = { session.finish() }) { Text("Остановить") }
                    TextButton(onClick = { session.finish(keep = false) }) { Text("Отменить") }
                }
            } else {
                if (voicePath != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SnapOutlinedButton(
                            enabled = !speaker.active && !permissionPending,
                            onClick = { if (session.playing) session.stopPlayback() else session.play(voicePath) },
                        ) { Text(if (session.playing) "Остановить" else "Воспроизвести") }
                        TextButton(onClick = session::remove, enabled = enabled) { Text("Удалить") }
                    }
                }
                SnapOutlinedButton(
                    enabled = enabled && !speaker.active && !session.playing && !permissionPending,
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            session.record()
                        } else {
                            permissionPending = true
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                ) { Text(if (voicePath == null) "Записать заметку" else "Записать заново") }
                Text("До 5 минут. Запись хранится на устройстве.", style = MaterialTheme.typography.bodySmall)
                ListenButton(text, speaker, enabled = !session.playing && !permissionPending)
            }
            session.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
