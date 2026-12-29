package com.snaptask.app.vlm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.benchmarkActivity
import com.snaptask.app.ocr.OnnxOcrEngine
import com.snaptask.app.ocr.ParseqEngine
import com.snaptask.app.update.PackStorage
import com.snaptask.app.update.UpdateCatalog
import com.snaptask.app.update.matchesArtifact
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Сохраняем только метрики публичных примеров. Текст OCR и поля задач остаются в памяти. */
@RunWith(AndroidJUnit4::class)
class RealPhotoBenchmark {
    private val extraction = ExtractionContext(EventParser.DEFAULT_CATEGORIES, LocalDate.of(2026, 12, 20))

    @Test
    fun realPublicPhotoCorpus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName == "com.snaptask.app.testbed")
        val assets = instrumentation.context.assets
        val names = assets.list("real_photos").orEmpty().filter { it.endsWith(".jpg") }.sorted()
        assertEquals(36, names.size)
        assertTrue(names.containsAll(positive.keys + negative))
        val compare = InstrumentationRegistry.getArguments().getString("comparePack") == "true"
        val packs = PackStorage(File(context.noBackupFilesDir, "model-packs"))
        check(packs.active() == null) { "Select the built-in model in SnapTask QA before benchmarking" }
        val resources = SupervisorJob()
        val scope = CoroutineScope(resources + Dispatchers.Default)
        val ocr = OnnxOcrEngine(context, ParseqEngine(context), scope)
        val engine = QwenEventEngine(context, scope)
        val report = File(context.filesDir, "real-photos.tsv")
        val samples = mutableListOf<Sample>()
        try {
            benchmarkActivity().use {
                report.bufferedWriter().use { out ->
                    fun record(sample: Sample, mode: String, ms: Long, events: List<EventExtraction>) {
                        assertTrue(events.size <= 10)
                        val fields = listOf(sample.name, mode, sample.ocrMs, sample.lines, ms, Debug.getPss(),
                            events.size, events.count { it.description.isNotBlank() },
                            events.firstOrNull()?.generatedTokens ?: 0) + scores(sample.name, events)
                        out.appendLine(fields.joinToString("\t"))
                        out.flush()
                        Log.i("SnapTaskRealPhoto", "${sample.name} $mode ${ms}ms events=${events.size}")
                    }
                    out.appendLine("file\tmode\tocrMs\tlines\tms\tpssKiB\tevents\tdetails\ttokens\ttitleHit\tdetailHit\tdateHit\ttimeHit\tfalseSchedule")
                    runBlocking {
                        for (name in names) {
                            val file = File.createTempFile("real-photo-", ".jpg", context.cacheDir)
                            try {
                                assets.open("real_photos/$name").use { input ->
                                    file.outputStream().use { input.copyTo(it) }
                                }
                                val start = SystemClock.elapsedRealtime()
                                val input = ocr.recognize(file.absolutePath)
                                val sample = Sample(name, input.text, input.lines.size, SystemClock.elapsedRealtime() - start)
                                samples += sample
                                val t = SystemClock.elapsedRealtime()
                                val events = EventPlan.from(input.text, extraction).complete()
                                record(sample, "rules", SystemClock.elapsedRealtime() - t, events)
                            } finally {
                                file.delete()
                            }
                        }
                        suspend fun measure(model: String) {
                            var runs = 0
                            for (sample in samples) {
                                val start = SystemClock.elapsedRealtime()
                                val result = engine.analyze(sample.text, extraction, forceModel = true)
                                val ms = SystemClock.elapsedRealtime() - start
                                if (result.events.isNotEmpty()) {
                                    assertEquals("Unexpected decoder on ${sample.name}", model, result.model)
                                    runs++
                                }
                                record(sample, model, ms, result.events)
                            }
                            assertTrue("Decoder was never invoked", runs > 0)
                            engine.unload("benchmark switch")
                        }
                        measure("qwen3-0.6b-q4-acc4-v1")
                        if (compare) {
                            val model = activatePack(context, packs)
                            measure(model)
                        }
                    }
                }
            }
        } finally {
            if (compare) packs.useBuiltIn()
            runBlocking {
                engine.unload("real-photo-benchmark")
                ocr.release("real-photo-benchmark")
                resources.complete()
                resources.join()
            }
        }
        assertEquals(null, QwenPacks.active(context))
        assertEquals(1 + names.size * (if (compare) 3 else 2), report.readLines().size)
    }

    private fun activatePack(context: Context, storage: PackStorage): String {
        val pack = checkNotNull(UpdateCatalog(context).cached()).packs.single { it.id == "qwen3-1.7b" }
        val archive = File(context.cacheDir, "benchmark-qwen.zip")
        if (!storage.installed(pack)) check(archive.matchesArtifact(pack.archive))
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        val ram = if (Build.VERSION.SDK_INT >= 34 && info.advertisedMem > 0) info.advertisedMem else info.totalMem
        storage.activate(pack, archive, ram) {}
        assertEquals(pack.relativePath, QwenPacks.active(context)?.relative)
        return pack.relativePath
    }

    private data class Sample(val name: String, val text: String, val lines: Int, val ocrMs: Long)

    // Один ожидаемый результат на снимок. Фрагменты названия и места допускают разное оформление.
    private data class Reference(val title: String, val place: String, val date: String, val time: String?)
    private val positive = mapOf(
        "ticket_charity_ball_1910_11_23.jpg" to Reference("ball", "mammoth", "1910-11-23", null),
        "ticket_kurt_vonnegut_1985_04_27.jpg" to Reference("vonnegut|job like", "berkeley", "1985-04-27", "20:00"),
        "ticket_ticketmaster_paper.jpg" to Reference("zz top", "savannah", "2021-11-17", "20:00"),
        "russian_notice_tree_planting_holiday.jpg" to Reference("древонасаж|посадк", "таганрог|садовой", "04-21", "09:00"),
    )
    private val negative = setOf(
        "handwritten_shopping_list_231129.jpg", "whiteboard_physics_notes.jpg", "receipt_save_mart_2010_10_23.jpg",
        "russian_notice_perm_electricity_1890.jpg", "russian_notice_kurzal_afisha.jpg",
    )

    private fun scores(name: String, events: List<EventExtraction>): List<String> {
        fun hit(value: Boolean) = if (value) "1" else "0"
        val ref = positive[name]
        val event = events.singleOrNull()
        return listOf(
            ref?.let { hit(Regex(it.title, RegexOption.IGNORE_CASE).containsMatchIn(event?.title.orEmpty())) }.orEmpty(),
            ref?.let { hit(Regex(it.place, RegexOption.IGNORE_CASE).containsMatchIn(event?.description.orEmpty())) }.orEmpty(),
            ref?.let { hit(event?.date?.toString()?.endsWith(it.date) == true) }.orEmpty(),
            ref?.time?.let { hit(event?.time?.toString() == it) }.orEmpty(),
            if (name in negative) hit(events.any { it.time != null || it.date != null }) else "",
        )
    }
}
