package com.snaptask.app.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Полностью офлайн-распознавание русской речи: Vosk small-ru (Kaldi) + AudioRecord
 * 16 кГц моно. Модель лежит zip-архивом в assets и один раз распаковывается в
 * filesDir. Потоковый частичный текст отдаётся в onPartial, остановка — по
 * endpoint от Vosk, по тишине после речи, по кнопке «Стоп» или по лимиту 30 с.
 */
@Singleton
class VoskSpeechRecognizer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val modelLock = Any()
    private val recognizeMutex = Mutex()
    private val stopRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var cachedModel: Model? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** Плавная остановка: текущая фраза финализируется и возвращается. */
    fun stop() {
        stopRequested.set(true)
    }

    /** Отмена: аудио и распознавание прерываются без финализации. */
    fun cancel() {
        cancelRequested.set(true)
        stopRequested.set(true)
    }

    suspend fun recognize(
        onReady: () -> Unit,
        onPartial: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        if (!hasPermission()) throw SecurityException("Нет разрешения на запись звука")
        // Сессии идут строго последовательно: отмена предыдущей должна завершиться
        // до сброса флагов новой записи.
        recognizeMutex.withLock {
            stopRequested.set(false)
            cancelRequested.set(false)

            val model = loadModel()
            if (cancelRequested.get()) return@withLock ""

            val recognizer = Recognizer(model, SAMPLE_RATE.toFloat())
            try {
                recordAndRecognize(recognizer, onReady, onPartial)
            } finally {
                runCatching { recognizer.close() }
            }
        }
    }

    /**
     * Прогоняет готовый PCM-поток (16 кГц, моно, int16) через ту же модель и
     * Recognizer, что и микрофон. Используется инструментальным тестом на устройстве.
     */
    internal fun transcribePcm(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): String {
        require(sampleRate == SAMPLE_RATE) { "Ожидается частота $SAMPLE_RATE Гц" }
        val model = loadModel()
        val recognizer = Recognizer(model, SAMPLE_RATE.toFloat())
        try {
            val accumulated = StringBuilder()
            val chunkSamples = CHUNK_BYTES / 2
            var offset = 0
            while (offset < samples.size) {
                val count = minOf(chunkSamples, samples.size - offset)
                val chunk = samples.copyOfRange(offset, offset + count)
                if (recognizer.acceptWaveForm(chunk, count)) {
                    val segment = parseText(recognizer.result)
                    if (segment.isNotBlank()) appendSegment(accumulated, segment)
                }
                offset += count
            }
            val tail = parseText(recognizer.finalResult)
            if (tail.isNotBlank()) appendSegment(accumulated, tail)
            return accumulated.toString().trim()
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private fun loadModel(): Model {
        cachedModel?.let { return it }
        synchronized(modelLock) {
            cachedModel?.let { return it }
            val dir = ensureModelFiles()
            val started = SystemClock.elapsedRealtime()
            return try {
                // Уровень WARNINGS не засоряет logcat отладочными сообщениями Kaldi.
                runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
                val model = Model(dir.absolutePath)
                Log.i(TAG, "Vosk model loaded in ${SystemClock.elapsedRealtime() - started} ms")
                cachedModel = model
                model
            } catch (e: Exception) {
                File(context.filesDir, "vosk-models/version").delete()
                throw IOException("Не удалось загрузить голосовую модель", e)
            }
        }
    }

    private fun ensureModelFiles(): File {
        val root = File(context.filesDir, "vosk-models")
        val target = File(root, MODEL_DIR)
        val marker = File(root, MARKER_NAME)
        if (isModelReady(root, target, marker)) return target

        synchronized(modelLock) {
            if (isModelReady(root, target, marker)) return target
            val started = SystemClock.elapsedRealtime()
            Log.i(TAG, "Unpacking Vosk model from assets/$MODEL_ASSET")
            root.deleteRecursively()
            root.mkdirs()
            val tempRoot = File(root, "tmp")
            tempRoot.mkdirs()
            val canonicalTemp = tempRoot.canonicalPath + File.separator

            context.assets.open(MODEL_ASSET).use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name.replace('\\', '/')
                        if (name.contains("..") || name.startsWith("/")) continue
                        val output = File(tempRoot, name)
                        if (!output.canonicalPath.startsWith(canonicalTemp) &&
                            output.canonicalPath != tempRoot.canonicalPath
                        ) {
                            continue
                        }
                        if (entry.isDirectory) {
                            output.mkdirs()
                        } else {
                            output.parentFile?.mkdirs()
                            output.outputStream().use { stream -> zip.copyTo(stream, 1 shl 20) }
                        }
                    }
                }
            }

            val extracted = File(tempRoot, MODEL_DIR)
            if (!extracted.isDirectory) {
                root.deleteRecursively()
                throw IOException("В архиве голосовой модели нет каталога $MODEL_DIR")
            }
            if (target.exists()) target.deleteRecursively()
            if (!extracted.renameTo(target)) {
                root.deleteRecursively()
                throw IOException("Не удалось распаковать голосовую модель")
            }
            tempRoot.deleteRecursively()
            val missing = REQUIRED_FILES.firstOrNull { (path, minSize) ->
                val file = File(target, path)
                !file.isFile || file.length() < minSize
            }
            if (missing != null) {
                root.deleteRecursively()
                throw IOException("Повреждён файл голосовой модели: ${missing.first}")
            }
            marker.writeText(MODEL_VERSION)
            Log.i(
                TAG,
                "Vosk model unpacked in ${SystemClock.elapsedRealtime() - started} ms, " +
                    "${target.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024 / 1024} MB",
            )
            return target
        }
    }

    private fun isModelReady(root: File, target: File, marker: File): Boolean {
        if (!marker.isFile || marker.readText() != MODEL_VERSION) return false
        return REQUIRED_FILES.all { (path, minSize) ->
            val file = File(target, path)
            file.isFile && file.length() >= minSize
        }
    }

    private fun recordAndRecognize(
        recognizer: Recognizer,
        onReady: () -> Unit,
        onPartial: (String) -> Unit,
    ): String {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufferSize = max(
            if (minBuffer > 0) minBuffer * 2 else CHUNK_BYTES * 4,
            CHUNK_BYTES * 4,
        )
        val recorder = createRecorder(bufferSize)
            ?: throw IllegalStateException("Не удалось открыть микрофон")
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("Микрофон недоступен")
            }
            onReady()

            val chunk = ByteArray(CHUNK_BYTES)
            val accumulated = StringBuilder()
            val startedAt = SystemClock.elapsedRealtime()
            var lastPartialAt = startedAt
            var lastPartial = ""
            var lastEmitted = ""
            var hasSpeech = false
            var peakRms = 0.0
            var silenceMs = 0L
            var endpointReached = false
            var readErrors = 0

            while (!cancelRequested.get() && !stopRequested.get()) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                if (elapsed >= MAX_DURATION_MS) break

                val read = recorder.read(chunk, 0, chunk.size)
                if (read <= 0) {
                    readErrors++
                    if (readErrors >= 5) break
                    continue
                }
                readErrors = 0

                val rms = rmsOf(chunk, read)
                peakRms = max(peakRms, rms)
                val loud = rms >= VOICE_RMS_THRESHOLD
                if (loud) {
                    hasSpeech = true
                    silenceMs = 0
                } else if (hasSpeech) {
                    silenceMs += CHUNK_MS
                    if (rms >= max(QUIET_RMS_MIN, peakRms * QUIET_RMS_RATIO)) {
                        // Фоновый шум после речи не считаем тишиной.
                        silenceMs = 0
                    }
                }

                val endpoint = recognizer.acceptWaveForm(chunk, read)
                if (endpoint) {
                    val segment = parseText(recognizer.result)
                    if (segment.isNotBlank()) {
                        appendSegment(accumulated, segment)
                        hasSpeech = true
                    }
                    if (accumulated.isNotBlank()) {
                        val full = accumulated.toString()
                        if (full != lastEmitted) {
                            lastEmitted = full
                            onPartial(full)
                        }
                        endpointReached = true
                        break
                    }
                } else {
                    val partial = parseText(recognizer.partialResult)
                    if (partial.isNotBlank()) {
                        hasSpeech = true
                        if (partial != lastPartial) {
                            lastPartial = partial
                            lastPartialAt = SystemClock.elapsedRealtime()
                        }
                        val full = if (accumulated.isEmpty()) partial else "${accumulated.trim()} $partial"
                        if (full != lastEmitted) {
                            lastEmitted = full
                            onPartial(full)
                        }
                    }
                }

                val now = SystemClock.elapsedRealtime()
                val hasText = accumulated.isNotBlank() || lastPartial.isNotBlank()
                // Тишина после речи: Vosk обычно сам даёт endpoint, это запасной автостоп.
                if (hasSpeech && hasText &&
                    silenceMs >= SILENCE_STOP_MS &&
                    now - lastPartialAt >= SILENCE_STOP_MS
                ) {
                    break
                }
                // Пользователь молчит с самого начала — не держим шит 30 секунд.
                if (!hasSpeech && elapsed >= NO_SPEECH_TIMEOUT_MS) break
            }

            if (!cancelRequested.get() && !endpointReached) {
                val tail = parseText(recognizer.finalResult)
                if (tail.isNotBlank() && !accumulated.endsWith(tail)) {
                    appendSegment(accumulated, tail)
                }
            }
            return if (cancelRequested.get()) "" else accumulated.toString().trim()
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    private fun createRecorder(bufferSize: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        for (source in sources) {
            val recorder = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
            }.getOrNull() ?: continue
            if (recorder.state == AudioRecord.STATE_INITIALIZED) return recorder
            runCatching { recorder.release() }
        }
        return null
    }

    private fun appendSegment(accumulated: StringBuilder, segment: String) {
        if (accumulated.isNotEmpty()) accumulated.append(' ')
        accumulated.append(segment.trim())
    }

    private fun parseText(json: String): String = runCatching {
        val obj = JSONObject(json)
        obj.optString("text").ifBlank { obj.optString("partial") }.trim()
    }.getOrDefault("")

    private fun rmsOf(bytes: ByteArray, length: Int): Double {
        val samples = length / 2
        if (samples <= 0) return 0.0
        var sum = 0.0
        var index = 0
        while (index + 1 < length) {
            val sample = ((bytes[index + 1].toInt() shl 8) or (bytes[index].toInt() and 0xFF)).toShort()
            val value = sample.toDouble()
            sum += value * value
            index += 2
        }
        return sqrt(sum / samples)
    }

    private companion object {
        const val TAG = "SnapTaskVoice"
        const val MODEL_ASSET = "vosk/vosk-model-small-ru-0.22.zip"
        const val MODEL_DIR = "vosk-model-small-ru-0.22"
        const val MODEL_VERSION = "vosk-small-ru-0.22-v1"
        const val MARKER_NAME = "version"

        val REQUIRED_FILES = listOf(
            "am/final.mdl" to 10_000_000L,
            "conf/model.conf" to 100L,
            "conf/mfcc.conf" to 50L,
            "graph/HCLr.fst" to 20_000_000L,
            "graph/Gr.fst" to 20_000_000L,
            "graph/phones/word_boundary.int" to 500L,
            "ivector/final.ie" to 5_000_000L,
            "ivector/final.dubm" to 50_000L,
            "ivector/final.mat" to 10_000L,
        )

        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = 3_200
        const val CHUNK_MS = 100L
        const val MAX_DURATION_MS = 30_000L
        const val NO_SPEECH_TIMEOUT_MS = 7_000L
        const val SILENCE_STOP_MS = 1_800L
        const val VOICE_RMS_THRESHOLD = 550.0
        const val QUIET_RMS_MIN = 350.0
        const val QUIET_RMS_RATIO = 0.22
    }
}
