package com.snaptask.app.vlm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.MainActivity
import com.snaptask.app.ocr.OnnxOcrEngine
import com.snaptask.app.ocr.ParseqEngine
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Repeated, synthetic input only. Log timings and field checks, never OCR or generated text. */
@RunWith(AndroidJUnit4::class)
class OfflineAnalysisBenchmark {
    @Test
    fun printedNoteAndActiveDecoder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName == "com.snaptask.app.testbed")
        val date = LocalDate.of(2026, 12, 19)
        val extraction = ExtractionContext(EventParser.DEFAULT_CATEGORIES, date.minusDays(4))
        val note = File.createTempFile("benchmark-", ".jpg", context.cacheDir)
        val resources = SupervisorJob()
        val scope = CoroutineScope(resources + Dispatchers.Default)
        val ocr = OnnxOcrEngine(context, ParseqEngine(context), scope)
        val engine = QwenEventEngine(context, scope)
        try {
            writeNote(note)
            // Keep the process in the foreground on devices that suspend background tests.
            ActivityScenario.launch(MainActivity::class.java).use {
                runBlocking {
                    repeat(4) { iteration ->
                        val start = SystemClock.elapsedRealtime()
                        val input = ocr.recognize(note.absolutePath)
                        val recognized = SystemClock.elapsedRealtime()
                        val normal = engine.analyze(input.text, extraction, forceModel = false)
                        val parsed = SystemClock.elapsedRealtime()
                        // The normal route can skip the decoder. Measure it explicitly as well.
                        val forced = engine.analyze(input.text, extraction, forceModel = true)
                        val done = SystemClock.elapsedRealtime()
                        val detail = forced.events.firstOrNull()?.description.orEmpty()
                        Log.i(
                            "SnapTaskBench",
                            "run=$iteration ocrMs=${recognized - start} lines=${input.lines.size} " +
                                "route=${normal.model ?: "heuristic"} normalMs=${parsed - start} " +
                                "decoder=${forced.model} decoderMs=${done - parsed} " +
                                "tokens=${forced.events.firstOrNull()?.generatedTokens} detailLen=${detail.length}",
                        )
                        assertTrue(!input.isEmpty)
                        assertTrue(input.text.contains("15:30"))
                        assertTrue(input.text.contains("физике", ignoreCase = true))
                        assertTrue(forced.model != null)
                        for (result in listOf(normal, forced)) {
                            val event = result.events.single()
                            assertEquals(date, event.date)
                            assertEquals(LocalTime.of(15, 30), event.time)
                            assertTrue(event.title.isNotBlank())
                        }
                        assertTrue(forced.events.single().generatedTokens > 0)
                        assertTrue("Модель должна заполнить описание/детали", detail.length >= 4)
                    }
                }
            }
        } finally {
            runBlocking {
                engine.unload("benchmark")
                ocr.release("benchmark")
                resources.complete()
                resources.join()
            }
            note.delete()
        }
    }

    private fun writeNote(file: File) {
        val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 64f; color = Color.BLACK }
            canvas.drawText("Консультация по физике", 80f, 190f, paint)
            canvas.drawText("19.12.2026 в 15:30", 80f, 340f, paint)
            canvas.drawText("Кабинет 203", 80f, 490f, paint)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        } finally {
            bitmap.recycle()
        }
    }
}
