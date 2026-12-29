package com.snaptask.app.vlm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.benchmarkActivity
import com.snaptask.app.ocr.OnnxOcrEngine
import com.snaptask.app.ocr.ParseqEngine
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Only fixed public fixtures and test cards. Never scan the gallery or task database. */
@RunWith(AndroidJUnit4::class)
class RussianPhotoBenchmark {
    private val context = ExtractionContext(EventParser.DEFAULT_CATEGORIES, LocalDate.of(2026, 12, 20))

    @Test
    fun russianDocuments() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        assumeTrue(app.packageName == "com.snaptask.app.testbed")
        val assets = instrumentation.context.assets
        val samples = assets.open("russian_photos/cases.tsv").bufferedReader().use { it.readLines().drop(1) }
        val resources = SupervisorJob()
        val ocr = OnnxOcrEngine(app, ParseqEngine(app), CoroutineScope(resources + Dispatchers.Default))
        val report = File(app.filesDir, "russian-photos.tsv")
        try {
            benchmarkActivity().use {
                report.bufferedWriter().use { out ->
                    out.appendLine("sample\tocrMs\tpssKiB\twords\twordHits\tnumbers\tnumberHits\tdate\ttime\ttitle\tdetail")
                    runBlocking {
                        for (sample in samples) {
                            val fields = sample.split('\t')
                            require(fields.size == 7)
                            val (name, card, reference, date, time) = fields
                            val file = File.createTempFile("ru-", ".jpg", app.cacheDir)
                            try {
                                if (card == "-") {
                                    assets.open("russian_photos/$name").use { input ->
                                        file.outputStream().use { input.copyTo(it) }
                                    }
                                } else draw(file, card)
                                val input = ocr.recognize(file.absolutePath)
                                val events = EventPlan.from(input.text, context).complete()
                                val event = events.firstOrNull { it.time.toString() == time } ?: events.firstOrNull()
                                val tokens = Regex("""[\p{L}]+|\d+""")
                                fun tokensOf(value: String) = tokens.findAll(value.lowercase().replace('ё', 'е'))
                                    .map { it.value }.toSet()
                                val expected = tokensOf(reference)
                                val recognized = tokensOf(input.text)
                                val (numbers, words) = expected.partition { it.first().isDigit() }
                                fun score(label: String, value: String?) = when {
                                    label == "-" -> "-"
                                    value?.contains(label, ignoreCase = true) == true -> "1"
                                    else -> "0"
                                }
                                val values = listOf(name, input.durationMs, Debug.getPss(), words.size,
                                    words.count { it in recognized }, numbers.size, numbers.count { it in recognized },
                                    if (date == "null") score(date, events.firstNotNullOfOrNull { it.date }.toString())
                                    else score(date, event?.date.toString()),
                                    if (time == "null") score(time, events.firstNotNullOfOrNull { it.time }.toString())
                                    else score(time, event?.time.toString()),
                                    score(fields[5], event?.title), score(fields[6], event?.description))
                                out.appendLine(values.joinToString("\t"))
                                out.flush()
                            } finally {
                                file.delete()
                            }
                        }
                    }
                }
            }
        } finally {
            runBlocking {
                ocr.release("russian-photo-benchmark")
                resources.complete()
                resources.join()
            }
        }
        assertTrue(samples.isNotEmpty() && report.readLines().size == samples.size + 1)
    }

    private fun draw(file: File, spec: String) {
        val bitmap = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val lines = spec.split('~')
            val style = lines.first().toInt()
            canvas.drawColor(Color.rgb(245, 240, 218))
            canvas.rotate(style * .55f, 640f, 400f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 52f
                typeface = Typeface.create(if (style < 0) "serif" else "sans-serif", if (style < 0) 2 else 0)
                color = if (style > 1) Color.rgb(118, 110, 108) else Color.rgb(16, 36, 90)
            }
            lines.drop(1).forEachIndexed { index, text ->
                require(paint.measureText(text) < 1170f) { text }
                canvas.drawText(text, 60f, 136f + index * 110f, paint)
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 78, it)) }
        } finally {
            bitmap.recycle()
        }
    }
}
