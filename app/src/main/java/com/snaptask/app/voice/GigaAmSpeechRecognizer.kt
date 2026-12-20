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
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Полностью офлайн-распознавание русской речи: GigaAM v3 E2E RNNT (int8, sherpa-onnx)
 * + AudioRecord 16 кГц моно. Модель распознаёт пунктуацию, заглавные буквы и
 * нормализует числа, поэтому текст почти не требует постобработки.
 *
 * GigaAM — офлайн-модель (не потоковая): сначала записываем фразу с автостопом
 * по тишине (или по кнопке «Стоп», или по лимиту 30 с), затем декодируем.
 * Длинные записи режутся на сегменты до 24 с по паузам, потому что модель
 * обучена на фрагментах до ~30 с.
 *
 * Модель остаётся в памяти процесса: в sherpa-onnx 2.0.4 на Android повторное
 * создание `OfflineRecognizer` после `release()` зависает (проверено на устройстве),
 * поэтому GigaAM не участвует в выгрузке Qwen/OCR по таймауту и trim memory.
 */
@Singleton
class GigaAmSpeechRecognizer @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val modelLock = Any()
    private val recognizeMutex = Mutex()
    private val stopRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var cachedRecognizer: OfflineRecognizer? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** Плавная остановка: запись завершается, уже сказанное распознаётся. */
    fun stop() {
        stopRequested.set(true)
    }

    /** Отмена: аудио и распознавание прерываются без результата. */
    fun cancel() {
        cancelRequested.set(true)
        stopRequested.set(true)
    }

    suspend fun recognize(
        onReady: () -> Unit,
        onPartial: (String) -> Unit,
        onDecoding: () -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        if (!hasPermission()) throw SecurityException("Нет разрешения на запись звука")
        // Сессии идут строго последовательно: отмена предыдущей должна завершиться
        // до сброса флагов новой записи.
        recognizeMutex.withLock {
            stopRequested.set(false)
            cancelRequested.set(false)

            val recognizer = loadRecognizer()
            if (cancelRequested.get()) return@withLock ""

            val samples = record(onReady)
            if (cancelRequested.get() || samples.isEmpty()) return@withLock ""
            onDecoding()
            decodeLong(recognizer, samples)
        }
    }

    /**
     * Прогоняет готовый PCM-поток (16 кГц, моно, int16) через ту же модель, что и
     * микрофон. Используется инструментальным тестом на устройстве.
     */
    internal fun transcribePcm(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): String {
        require(sampleRate == SAMPLE_RATE) { "Ожидается частота $SAMPLE_RATE Гц" }
        if (samples.isEmpty()) return ""
        val recognizer = loadRecognizer()
        val floats = FloatArray(samples.size) { samples[it] / 32768f }
        return decodeLong(recognizer, floats)
    }

    private fun loadRecognizer(): OfflineRecognizer {
        cachedRecognizer?.let { return it }
        synchronized(modelLock) {
            cachedRecognizer?.let { return it }
            val dir = ensureModelFiles()
            val started = SystemClock.elapsedRealtime()
            return try {
                val config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(
                        sampleRate = SAMPLE_RATE,
                        featureDim = FEATURE_DIM,
                        dither = 0f,
                    ),
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = File(dir, "encoder.int8.onnx").absolutePath,
                            decoder = File(dir, "decoder.onnx").absolutePath,
                            joiner = File(dir, "joiner.onnx").absolutePath,
                        ),
                        tokens = File(dir, "tokens.txt").absolutePath,
                        numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                        debug = false,
                        modelType = MODEL_TYPE,
                    ),
                    decodingMethod = "greedy_search",
                )
                val recognizer = OfflineRecognizer(null, config)
                Log.i(TAG, "GigaAM model loaded in ${SystemClock.elapsedRealtime() - started} ms")
                cachedRecognizer = recognizer
                recognizer
            } catch (e: Exception) {
                File(context.filesDir, "$MODEL_ROOT/version").delete()
                throw IOException("Не удалось загрузить голосовую модель", e)
            }
        }
    }

    private fun ensureModelFiles(): File {
        val root = File(context.filesDir, MODEL_ROOT)
        val target = File(root, MODEL_DIR)
        val marker = File(root, MARKER_NAME)
        if (isModelReady(target, marker)) return target

        synchronized(modelLock) {
            if (isModelReady(target, marker)) return target
            val started = SystemClock.elapsedRealtime()
            Log.i(TAG, "Copying GigaAM model from assets/$MODEL_ASSET")
            root.deleteRecursively()
            root.mkdirs()
            val tempRoot = File(root, "tmp")
            tempRoot.mkdirs()
            try {
                for ((name, minSize) in REQUIRED_FILES) {
                    val output = File(tempRoot, name)
                    context.assets.open("$MODEL_ASSET/$name").use { input ->
                        output.outputStream().use { stream -> input.copyTo(stream, 1 shl 20) }
                    }
                    if (output.length() < minSize) {
                        throw IOException("Повреждён файл голосовой модели: $name")
                    }
                }
                if (!tempRoot.renameTo(target)) {
                    throw IOException("Не удалось распаковать голосовую модель")
                }
            } catch (e: Exception) {
                root.deleteRecursively()
                throw if (e is IOException) e else IOException("Не удалось распаковать голосовую модель", e)
            }
            marker.writeText(MODEL_VERSION)
            Log.i(
                TAG,
                "GigaAM model prepared in ${SystemClock.elapsedRealtime() - started} ms, " +
                    "${target.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024 / 1024} MB",
            )
            return target
        }
    }

    private fun isModelReady(target: File, marker: File): Boolean {
        if (!marker.isFile || marker.readText() != MODEL_VERSION) return false
        return REQUIRED_FILES.all { (name, minSize) ->
            val file = File(target, name)
            file.isFile && file.length() >= minSize
        }
    }

    private fun record(onReady: () -> Unit): FloatArray {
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

            val pcm = ByteArrayOutputStream((MAX_DURATION_MS / CHUNK_MS * CHUNK_BYTES).toInt())
            val chunk = ByteArray(CHUNK_BYTES)
            val startedAt = SystemClock.elapsedRealtime()
            var hasSpeech = false
            var peakRms = 0.0
            var silenceMs = 0L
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
                pcm.write(chunk, 0, read)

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

                if (hasSpeech && silenceMs >= SILENCE_STOP_MS) break
                // Пользователь молчит с самого начала — не держим шит 30 секунд.
                if (!hasSpeech && elapsed >= NO_SPEECH_TIMEOUT_MS) break
            }

            if (cancelRequested.get()) return FloatArray(0)
            return toFloatSamples(pcm.toByteArray())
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

    /**
     * Декодирует запись; фрагменты длиннее 24 с режет по паузам (модель обучена
     * на сегментах до ~30 с и на длинном аудио теряет речь).
     */
    private fun decodeLong(recognizer: OfflineRecognizer, samples: FloatArray): String {
        val parts = splitForDecode(samples)
        val texts = ArrayList<String>(parts.size)
        for (part in parts) {
            if (cancelRequested.get()) return ""
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(part, SAMPLE_RATE)
                recognizer.decode(stream)
                val text = recognizer.getResult(stream).text.trim()
                if (text.isNotEmpty()) texts += text
            } finally {
                runCatching { stream.release() }
            }
        }
        return texts.joinToString(" ").trim()
    }

    private fun splitForDecode(samples: FloatArray): List<FloatArray> {
        val total = samples.size
        if (total <= MAX_SEGMENT_SAMPLES) return listOf(samples)
        val out = ArrayList<FloatArray>(2)
        var start = 0
        while (start < total) {
            val remaining = total - start
            if (remaining <= MAX_SEGMENT_SAMPLES) {
                if (remaining >= MIN_TAIL_SAMPLES) out += samples.copyOfRange(start, total)
                break
            }
            val minEnd = start + MIN_SEGMENT_SAMPLES
            val maxEnd = start + MAX_SEGMENT_SAMPLES
            var bestCenter = maxEnd
            var bestRms = Double.MAX_VALUE
            var frameStart = maxEnd - SPLIT_FRAME_SAMPLES
            while (frameStart >= minEnd) {
                val rms = rmsOfFloats(samples, frameStart, frameStart + SPLIT_FRAME_SAMPLES)
                if (rms < bestRms) {
                    bestRms = rms
                    bestCenter = frameStart + SPLIT_FRAME_SAMPLES / 2
                    if (rms < SPLIT_QUIET_RMS) break
                }
                frameStart -= SPLIT_FRAME_SAMPLES / 2
            }
            out += samples.copyOfRange(start, bestCenter)
            start = bestCenter
        }
        return out.ifEmpty { listOf(samples) }
    }

    private fun toFloatSamples(pcm: ByteArray): FloatArray {
        val count = pcm.size / 2
        val samples = FloatArray(count)
        var index = 0
        while (index < count) {
            val lo = pcm[index * 2].toInt() and 0xFF
            val hi = pcm[index * 2 + 1].toInt()
            samples[index] = ((hi shl 8) or lo).toShort() / 32768f
            index++
        }
        return samples
    }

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

    private fun rmsOfFloats(samples: FloatArray, from: Int, to: Int): Double {
        if (to <= from) return 0.0
        var sum = 0.0
        for (index in from until to) {
            val value = samples[index].toDouble() * 32768.0
            sum += value * value
        }
        return sqrt(sum / (to - from))
    }

    private companion object {
        const val TAG = "SnapTaskVoice"
        const val MODEL_ASSET = "asr/gigaam_v3_e2e_rnnt"
        const val MODEL_ROOT = "asr-models"
        const val MODEL_DIR = "gigaam-v3-e2e-rnnt"
        const val MODEL_VERSION = "gigaam-v3-e2e-rnnt-int8-v1"
        const val MARKER_NAME = "version"
        const val MODEL_TYPE = "nemo_transducer"
        const val FEATURE_DIM = 64

        val REQUIRED_FILES = listOf(
            "encoder.int8.onnx" to 200_000_000L,
            "decoder.onnx" to 1_000_000L,
            "joiner.onnx" to 500_000L,
            "tokens.txt" to 5_000L,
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

        const val MAX_SEGMENT_SAMPLES = 24 * SAMPLE_RATE
        const val MIN_SEGMENT_SAMPLES = 8 * SAMPLE_RATE
        const val MIN_TAIL_SAMPLES = SAMPLE_RATE / 5
        const val SPLIT_FRAME_SAMPLES = SAMPLE_RATE / 10
        const val SPLIT_QUIET_RMS = 320.0
    }
}
