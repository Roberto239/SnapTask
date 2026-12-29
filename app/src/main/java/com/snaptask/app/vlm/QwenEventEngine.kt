package com.snaptask.app.vlm

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.IdleModelUnloader
import com.snaptask.app.domain.ModelMemory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Простые записи и однозначные расписания не требуют загрузки декодера. */
@Singleton
class QwenEventEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
) : VlmEngine {
    private val mutex = Mutex()
    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private var decoder: QwenDecoder? = null
    private var loaded: QwenPacks.Pack? = null
    private var failed: QwenPacks.Pack? = null
    private val unloader: IdleModelUnloader = IdleModelUnloader(scope, ModelMemory.IDLE_TIMEOUT_MS) { token, forced ->
        scope.launch {
            mutex.withLock {
                if (forced || this@QwenEventEngine.unloader.isCurrent(token)) closeLocked()
            }
        }
    }

    override suspend fun extractEvent(ocrText: String, context: ExtractionContext): EventExtraction =
        extractEvents(ocrText, context).firstOrNull() ?: error("Нет текста для анализа")

    override suspend fun extractEvents(ocrText: String, context: ExtractionContext): List<EventExtraction> =
        analyze(ocrText, context, forceModel = false).events

    override suspend fun describeEvents(ocrText: String, context: ExtractionContext): List<EventExtraction> =
        try {
            analyze(ocrText, context, forceModel = true).events
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Photo decoder unavailable (${e.javaClass.simpleName}); using layout parser")
            extractEvents(ocrText, context)
        }

    /** Для инструментальных измерений: исключает попадание в эвристику вместо запуска весов. */
    internal data class Run(val events: List<EventExtraction>, val model: String?)

    internal suspend fun analyze(
        text: String,
        extraction: ExtractionContext,
        forceModel: Boolean,
    ): Run = withContext(Dispatchers.Default) {
        val started = System.nanoTime()
        val plan = EventPlan.from(text, extraction)
        if (plan.size == 0) return@withContext Run(emptyList(), null)
        var model: String? = null
        val output = if (plan.needsModel || forceModel) {
            mutex.withLock {
                unloader.cancel()
                try {
                    val deadline = if (forceModel) Long.MAX_VALUE else started + SOFT_BUDGET_NS
                    generate(plan, deadline).also { model = loaded?.relative ?: MODEL_SET }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    closeLocked()
                    if (forceModel) throw e
                    Log.w(TAG, "Decoder unavailable (${e.javaClass.simpleName})")
                    null
                } finally {
                    if (decoder != null) unloader.touch()
                }
            }
        } else null
        val events = plan.complete(output?.text.orEmpty(), output?.tokens ?: 0)
        val elapsed = (System.nanoTime() - started) / 1_000_000L
        Log.i(TAG, "Events=${events.size} model=${model ?: "heuristic"} tokens=${output?.tokens ?: 0} duration=${elapsed}ms")
        Run(events.map { it.copy(durationMs = elapsed, usedModel = output != null) }, model)
    }

    fun release(reason: String) {
        Log.i(TAG, "Release Qwen model requested ($reason)")
        unloader.releaseNow()
    }

    suspend fun unload(reason: String) {
        mutex.withLock {
            Log.i(TAG, "Unloading Qwen model ($reason)")
            closeLocked()
        }
    }

    private fun closeLocked() {
        unloader.cancel()
        val current = decoder
        decoder = null
        loaded = null
        runCatching { current?.close() }
    }

    private suspend fun generate(plan: EventPlan, deadline: Long): QwenOutput {
        val chosen = ModelChoice.selected(context)
        val pack = if (chosen == ModelChoice.PACK_17B) {
            QwenPacks.active(context)?.takeUnless { it == failed }
        } else null
        if (pack != null) {
            try {
                return ensureLoaded(pack).generate(plan, deadline)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Граф может загрузиться успешно и оказаться несовместимым только при первом запуске.
                failed = pack
                closeLocked()
                Log.w(TAG, "Incompatible Qwen pack (${e.javaClass.simpleName}); using bundled decoder")
            }
        } else if (loaded != null) {
            closeLocked()
        }
        currentCoroutineContext().ensureActive()
        return ensureLoaded(null).generate(plan, deadline)
    }

    private fun ensureLoaded(pack: QwenPacks.Pack?): QwenDecoder {
        if (loaded == pack) decoder?.let { return it }
        closeLocked()
        val dir = pack?.dir ?: ensureModelFiles()
        if (pack != null) {
            // Служебные id и BPE ChatML должны совпадать с используемым токенизатором Qwen3.
            for (file in listOf("tokens.txt", "merges.txt")) {
                context.assets.open("qwen/$file").use { require(it.readBytes().contentEquals(File(dir, file).readBytes())) }
            }
        }
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val weights = File(dir, "model.onnx").length() + File(dir, "model.onnx_data").length()
        check(!memory.lowMemory && memory.availMem > weights + memory.threshold + 192L * 1024 * 1024)
        val tokenizer = QwenTokenizer(
            tokens = File(dir, "tokens.txt").readLines(Charsets.UTF_8),
            mergeLines = File(dir, "merges.txt").readLines(Charsets.UTF_8),
        )
        val session = OrtSession.SessionOptions().use { options ->
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            options.setIntraOpNumThreads(4)
            options.setInterOpNumThreads(1)
            environment.createSession(File(dir, "model.onnx").absolutePath, options)
        }
        try {
            return QwenDecoder(environment, session, tokenizer).also {
                loaded = pack
                decoder = it
            }
        } catch (e: Exception) {
            session.close()
            throw e
        }
    }

    private fun ensureModelFiles(): File {
        val dir = File(context.filesDir, "qwen-models")
        val marker = File(dir, "version")
        if (marker.isFile && marker.readText() == MODEL_SET &&
            MODEL_FILES.all { (name, min) -> File(dir, name).let { it.isFile && it.length() >= min } }
        ) return dir
        dir.mkdirs()
        for ((name, minSize) in MODEL_FILES) {
            val target = File(dir, name)
            val temporary = File(dir, "$name.tmp")
            try {
                context.assets.open("qwen/$name").use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output, 1 shl 20) }
                }
                check(temporary.length() >= minSize) { "Повреждён файл модели $name" }
                check(temporary.renameTo(target)) { "Не удалось сохранить файл модели $name" }
            } finally {
                temporary.delete()
            }
        }
        marker.writeText(MODEL_SET)
        return dir
    }

    private companion object {
        const val TAG = "SnapTaskEvent"
        const val SOFT_BUDGET_NS = 2_800_000_000L
        const val MODEL_SET = "qwen3-0.6b-q4-acc4-v1"
        val MODEL_FILES = listOf(
            "tokens.txt" to 1_000_000L, "merges.txt" to 1_200_000L,
            "model.onnx" to 300_000L, "model.onnx_data" to 400_000_000L,
        )
    }
}
