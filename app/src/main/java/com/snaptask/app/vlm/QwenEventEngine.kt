package com.snaptask.app.vlm

import android.content.Context
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.IdleModelUnloader
import com.snaptask.app.domain.ModelMemory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Офлайн-извлечение события из OCR-текста или голоса компактной языковой моделью
 * Qwen3-0.6B (int4 ONNX, декодер с KV-кэшем). Простые тексты разбираются
 * эвристикой, сложные — Qwen; результат в любом случае проверяет EventParser.
 * Сессия выгружается из памяти после простоя и при нехватке памяти,
 * затем пересоздаётся при необходимости.
 */
@Singleton
class QwenEventEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
) : VlmEngine {

    private val mutex = Mutex()
    private val environment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    @Volatile
    private var tokenizer: QwenTokenizer? = null

    @Volatile
    private var decoder: OrtSession? = null

    private val unloader = IdleModelUnloader(scope, ModelMemory.IDLE_TIMEOUT_MS) { token, forced ->
        if (!forced) Log.i(TAG, "Qwen model idle for ${ModelMemory.IDLE_TIMEOUT_MS / 1000}s")
        requestRelease(token, forced)
    }

    override suspend fun extractEvent(
        ocrText: String,
        context: ExtractionContext,
    ): EventExtraction = withContext(Dispatchers.Default) {
        var scheduleIdle = false
        try {
            mutex.withLock {
                unloader.cancel()
                try {
                    extractLocked(ocrText, context)
                } finally {
                    scheduleIdle = decoder != null || tokenizer != null
                }
            }
        } finally {
            if (scheduleIdle) unloader.touch()
        }
    }

    /** Немедленная (неблокирующая) выгрузка модели; безопасна для main thread. */
    fun release(reason: String) {
        Log.i(TAG, "Release Qwen model requested ($reason)")
        unloader.releaseNow()
    }

    /** Останавливает ожидание и освобождает сессию, дождавшись текущего анализа. */
    suspend fun unload(reason: String) {
        unloader.cancel()
        mutex.withLock {
            if (decoder == null && tokenizer == null) return@withLock
            Log.i(TAG, "Unloading Qwen model ($reason)")
            closeLocked()
        }
    }

    private fun requestRelease(token: Long, forced: Boolean) {
        scope.launch {
            mutex.withLock {
                if (!forced && !unloader.isCurrent(token)) return@withLock
                closeLocked()
            }
        }
    }

    private fun closeLocked() {
        unloader.cancel()
        val session = decoder
        decoder = null
        tokenizer = null
        if (session != null) {
            runCatching { session.close() }
            Log.i(TAG, "Qwen model released")
        }
    }

    /** Вызывается под mutex. Создаёт сессию и токенизатор при первом обращении. */
    private fun ensureLoaded(): Pair<QwenTokenizer, OrtSession> {
        val existing = tokenizer
        val existingDecoder = decoder
        if (existing != null && existingDecoder != null) return existing to existingDecoder
        ensureModelFiles()
        val loadedTokenizer = QwenTokenizer(
            tokens = File(modelDir, "tokens.txt").readLines(Charsets.UTF_8),
            mergeLines = File(modelDir, "merges.txt").readLines(Charsets.UTF_8),
        )
        val file = File(modelDir, "model.onnx")
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(4)
            setInterOpNumThreads(1)
        }
        val session = environment.createSession(file.absolutePath, options).also {
            Log.i(TAG, "Loaded Qwen3-0.6B model from ${file.absolutePath}")
        }
        tokenizer = loadedTokenizer
        decoder = session
        return loadedTokenizer to session
    }

    private suspend fun extractLocked(
        ocrText: String,
        context: ExtractionContext,
    ): EventExtraction {
        val started = System.currentTimeMillis()
        if (ocrText.isBlank()) throw IllegalStateException("Нет текста для анализа")

        // Гибридный маршрут: простые заметки идут без загрузки Qwen.
        if (!EventParser.shouldUseQwen(ocrText)) {
            val parsed = EventParser.parse(
                rawText = "",
                ocrText = ocrText,
                today = context.today,
                categories = context.categories,
            )
            val duration = System.currentTimeMillis() - started
            Log.i(TAG, "Route=heuristic in $duration ms (lines=${ocrText.lines().count { it.isNotBlank() }})")
            return parsed.toExtraction(
                rawText = "",
                durationMs = duration,
                generatedTokens = 0,
                usedModel = false,
            )
        }

        try {
            val (tok, dec) = ensureLoaded()
            val compact = OcrTextCompactor.compact(ocrText)
            val promptIds = buildPromptIds(compact, context, tok)
            val (generated, rawText) = generate(promptIds, tok, dec)
            val parsed = EventParser.parse(
                rawText = rawText,
                ocrText = ocrText,
                today = context.today,
                categories = context.categories,
                trustModelForShortNotes = true,
            )
            val duration = System.currentTimeMillis() - started
            Log.i(
                TAG,
                "Route=Qwen in $duration ms (prompt=${promptIds.size} tokens, generated=${generated.size})",
            )
            return parsed.toExtraction(
                rawText = rawText,
                durationMs = duration,
                generatedTokens = generated.size,
                usedModel = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Qwen failed, falling back to heuristic", e)
            val parsed = EventParser.parse(
                rawText = "",
                ocrText = ocrText,
                today = context.today,
                categories = context.categories,
            )
            val duration = System.currentTimeMillis() - started
            Log.i(TAG, "Route=heuristic-fallback in $duration ms")
            return parsed.toExtraction(
                rawText = "",
                durationMs = duration,
                generatedTokens = 0,
                usedModel = false,
            )
        }
    }

    private fun EventParser.ParsedEvent.toExtraction(
        rawText: String,
        durationMs: Long,
        generatedTokens: Int,
        usedModel: Boolean,
    ): EventExtraction = EventExtraction(
        title = title,
        description = description,
        date = date,
        time = time,
        category = category,
        priority = priority,
        recurrence = recurrence,
        checklist = checklist,
        rawText = rawText,
        durationMs = durationMs,
        generatedTokens = generatedTokens,
        usedModel = usedModel,
    )

    private fun buildPromptIds(
        compactOcr: String,
        context: ExtractionContext,
        tokenizer: QwenTokenizer,
    ): IntArray {
        val ids = ArrayList<Int>(400)
        ids += QwenTokenizer.IM_START
        tokenizer.encode("system\n${buildSystemPrompt(context)}").forEach { ids += it }
        ids += QwenTokenizer.IM_END
        tokenizer.encode("\n").forEach { ids += it }
        ids += QwenTokenizer.IM_START
        tokenizer.encode("user\nТекст:\n$compactOcr\nОтветь ровно 8 строками:").forEach { ids += it }
        ids += QwenTokenizer.IM_END
        tokenizer.encode("\n").forEach { ids += it }
        ids += QwenTokenizer.IM_START
        tokenizer.encode("assistant\n").forEach { ids += it }
        ids += QwenTokenizer.THINK_OPEN
        tokenizer.encode("\n\n").forEach { ids += it }
        ids += QwenTokenizer.THINK_CLOSE
        tokenizer.encode("\n\n").forEach { ids += it }
        return ids.toIntArray()
    }

    private fun buildSystemPrompt(context: ExtractionContext): String {
        val todayText = context.today.format(DATE_FORMAT)
        val tomorrowText = context.today.plusDays(1).format(DATE_FORMAT)
        val weekday = WEEKDAYS[context.today.dayOfWeek.value - 1]
        val categories = context.categories
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(12)
            .joinToString(", ")
            .ifBlank { "нет" }
        return "Ты извлекаешь задачу или событие из текста. Используй только факты из текста, " +
            "не выдумывай. Ответь по-русски ровно 8 строками «Поле: значение» без пояснений и пустых строк.\n" +
            "Название: короткое понятное название задачи по смыслу\n" +
            "Описание: детали одной строкой — место, адрес, кабинет, что взять, номер заказа. " +
            "Не повторяй название, дату и время; если деталей нет — пусто\n" +
            "Дата: ДД.ММ.ГГГГ (сегодня $todayText, $weekday) или пусто\n" +
            "Время: ЧЧ:ММ или пусто\n" +
            "Категория: одна из [$categories] или пусто\n" +
            "Приоритет: Низкий, Обычный, Высокий, Срочный или пусто\n" +
            "Повторение: Нет, Ежедневно, Еженедельно, Ежемесячно, По будням, Каждые 2 недели, Ежегодно или пусто\n" +
            "Чек-лист: пункты через «;» только если в тексте реальный список дел или покупок, иначе пусто\n" +
            "Пример 1:\n" +
            "Текст: завтра в 10 позвонить маме, срочно\n" +
            "Название: Позвонить маме\n" +
            "Описание: пусто\n" +
            "Дата: $tomorrowText\n" +
            "Время: 10:00\n" +
            "Категория: пусто\n" +
            "Приоритет: Срочный\n" +
            "Повторение: Нет\n" +
            "Чек-лист: пусто\n" +
            "Пример 2:\n" +
            "Текст: завтра в 15:00 врач, кабинет 12, взять полис и паспорт\n" +
            "Название: Приём у врача\n" +
            "Описание: Кабинет 12, взять полис и паспорт\n" +
            "Дата: $tomorrowText\n" +
            "Время: 15:00\n" +
            "Категория: пусто\n" +
            "Приоритет: Обычный\n" +
            "Повторение: Нет\n" +
            "Чек-лист: пусто"
    }

    private fun generate(
        promptIds: IntArray,
        tokenizer: QwenTokenizer,
        decoder: OrtSession,
    ): Pair<List<Int>, String> {
        val seq = promptIds.size
        val generated = ArrayList<Int>(MAX_NEW_TOKENS)
        var pastResult: OrtSession.Result? = null
        try {
            val inputs = prefillInputs(promptIds)
            val prefill = try {
                decoder.run(inputs)
            } finally {
                inputs.values.forEach { runCatching { it.close() } }
            }
            pastResult = prefill
            var next = argmaxLastLogits(prefill)
            var steps = 0
            while (generated.size < MAX_NEW_TOKENS && steps < MAX_NEW_TOKENS) {
                if (next == QwenTokenizer.EOS || next == QwenTokenizer.EOT) break
                generated += next
                if (generated.size >= MAX_NEW_TOKENS) break
                if (next == QwenTokenizer.NEWLINE_TOKEN) {
                    val partial = tokenizer.decode(generated)
                    if (EventParser.hasCompleteAnswer(partial)) break
                }
                val previous = pastResult ?: break
                val created = ArrayList<OnnxTensor>(4)
                val inputs = HashMap<String, OnnxTensor>(3 + LAYERS * 2)
                val result = try {
                    inputs["input_ids"] = longTensor(longArrayOf(next.toLong()), longArrayOf(1, 1)).also { created += it }
                    val total = seq + generated.size
                    inputs["attention_mask"] = longTensor(LongArray(total) { 1L }, longArrayOf(1, total.toLong())).also { created += it }
                    inputs["num_logits_to_keep"] = keepOneTensor().also { created += it }
                    for (layer in 0 until LAYERS) {
                        inputs["past_key_values.$layer.key"] =
                            previous.get("present.$layer.key").orElseThrow() as OnnxTensor
                        inputs["past_key_values.$layer.value"] =
                            previous.get("present.$layer.value").orElseThrow() as OnnxTensor
                    }
                    decoder.run(inputs)
                } catch (e: Exception) {
                    created.forEach { runCatching { it.close() } }
                    throw e
                }
                created.forEach { runCatching { it.close() } }
                pastResult?.close()
                pastResult = result
                next = argmaxLastLogits(result)
                steps++
            }
        } finally {
            pastResult?.close()
        }
        val text = tokenizer.decode(generated).trim()
        return generated to text
    }

    private fun prefillInputs(promptIds: IntArray): Map<String, OnnxTensor> {
        val seq = promptIds.size
        val inputs = HashMap<String, OnnxTensor>(3 + LAYERS * 2)
        // Входные тензоры живут до конца decoder.run(); после запуска они закрываются.
        val ids = longTensor(promptIds.map { it.toLong() }.toLongArray(), longArrayOf(1, seq.toLong()))
        val mask = longTensor(LongArray(seq) { 1L }, longArrayOf(1, seq.toLong()))
        val keep = keepOneTensor()
        inputs["input_ids"] = ids
        inputs["attention_mask"] = mask
        inputs["num_logits_to_keep"] = keep
        for (layer in 0 until LAYERS) {
            inputs["past_key_values.$layer.key"] = emptyKvTensor()
            inputs["past_key_values.$layer.value"] = emptyKvTensor()
        }
        return inputs
    }

    private fun argmaxLastLogits(result: OrtSession.Result): Int {
        @Suppress("UNCHECKED_CAST")
        val logits = result.get("logits").orElseThrow().value as Array<Array<FloatArray>>
        val row = logits[0][0]
        var best = 0
        var bestValue = Float.NEGATIVE_INFINITY
        for (index in row.indices) {
            if (row[index] > bestValue) {
                bestValue = row[index]
                best = index
            }
        }
        return best
    }

    private fun longTensor(data: LongArray, shape: LongArray): OnnxTensor =
        OnnxTensor.createTensor(environment, directLongs(data), shape)

    private fun keepOneTensor(): OnnxTensor =
        OnnxTensor.createTensor(
            environment,
            ByteBuffer.allocateDirect(Long.SIZE_BYTES).order(ByteOrder.nativeOrder()).asLongBuffer().apply {
                put(1L)
                rewind()
            },
            longArrayOf(),
        )

    private fun emptyKvTensor(): OnnxTensor =
        OnnxTensor.createTensor(
            environment,
            ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder()).asFloatBuffer(),
            longArrayOf(1, KV_HEADS.toLong(), 0, HEAD_DIM.toLong()),
        )

    private fun directLongs(data: LongArray): LongBuffer =
        ByteBuffer.allocateDirect(data.size * Long.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()
            .apply {
                put(data)
                rewind()
            }

    private fun ensureModelFiles() {
        val dir = modelDir
        val marker = File(dir, "version")
        val ready = marker.isFile && marker.readText() == MODEL_SET &&
            MODEL_FILES.all { file ->
                val target = File(dir, file.first)
                target.isFile && target.length() >= file.second
            }
        if (ready) return

        synchronized(this) {
            if (marker.isFile && marker.readText() == MODEL_SET &&
                MODEL_FILES.all { File(dir, it.first).let { f -> f.isFile && f.length() >= it.second } }
            ) return

            Log.i(TAG, "Preparing Qwen3-0.6B model files in $dir")
            File(context.filesDir, "vlm-models").deleteRecursively()
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            for ((name, minSize) in MODEL_FILES) {
                val target = File(dir, name)
                val temporary = File(dir, "$name.tmp")
                context.assets.open("qwen/$name").use { input ->
                    temporary.outputStream().use { output ->
                        input.copyTo(output, 1 shl 20)
                    }
                }
                if (temporary.length() < minSize) {
                    temporary.delete()
                    throw IllegalStateException("Повреждён файл модели $name")
                }
                if (!temporary.renameTo(target)) {
                    temporary.copyTo(target, overwrite = true)
                    temporary.delete()
                }
                Log.i(TAG, "Copied $name (${target.length() / 1024 / 1024} MB)")
            }
            marker.writeText(MODEL_SET)
        }
    }

    private companion object {
        const val TAG = "SnapTaskEvent"
        const val MODEL_SET = "qwen3-0.6b-q4-acc4-v1"
        val MODEL_FILES = listOf(
            "tokens.txt" to 1_000_000L,
            "merges.txt" to 1_200_000L,
            "model.onnx" to 300_000L,
            "model.onnx_data" to 400_000_000L,
        )

        const val LAYERS = 28
        const val KV_HEADS = 8
        const val HEAD_DIM = 128
        const val MAX_NEW_TOKENS = 120

        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        val WEEKDAYS = arrayOf(
            "понедельник", "вторник", "среда", "четверг",
            "пятница", "суббота", "воскресенье",
        )
    }

    private val modelDir: File
        get() = File(context.filesDir, "qwen-models")
}
