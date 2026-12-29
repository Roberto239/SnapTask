package com.snaptask.app.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.inferenceWindow
import com.snaptask.app.vlm.EventParser
import com.snaptask.app.vlm.SpokenTextNormalizer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сквозная проверка голосового ввода на реальном устройстве: русская речь
 * (16 кГц, моно, PCM16 WAV) → копирование модели GigaAM v3 из assets →
 * sherpa-onnx → распознавание → SpokenTextNormalizer → EventParser.
 *
 * На Infinix/XOS `Usf_Hiber` замораживает instrumentation-процесс примерно через
 * 4 секунды, поэтому каждый сценарий — отдельный тест, и на устройстве его
 * запускают отдельным `am instrument` (по одному методу на процесс):
 * `-e class com.snaptask.app.voice.GigaAmModelInstrumentedTest#callMom`.
 */
@RunWith(AndroidJUnit4::class)
class GigaAmModelInstrumentedTest {
    @get:Rule val foreground = inferenceWindow()

    private val today = LocalDate.of(2026, 12, 15)

    @Test
    fun callMom() {
        runPhrase("tts_call_mom.wav") { event ->
            assertEquals("Позвонить маме", event.title)
            assertEquals(LocalDate.of(2026, 12, 16), event.date)
            assertEquals(LocalTime.of(10, 0), event.time)
        }
    }

    @Test
    fun weeklyTraining() {
        runPhrase("tts_training.wav") { event ->
            assertEquals("Тренировка", event.title)
            assertEquals(LocalDate.of(2026, 12, 15), event.date)
            assertEquals(LocalTime.of(19, 0), event.time)
            assertEquals(RecurrenceUnit.WEEKLY, event.recurrence)
        }
    }

    @Test
    fun doctorDecemberFifth() {
        runPhrase("tts_doctor.wav") { event ->
            assertEquals("Позвонить врачу", event.title)
            assertEquals(5, event.date?.dayOfMonth)
            assertEquals(12, event.date?.monthValue)
            assertEquals(LocalTime.of(10, 0), event.time)
        }
    }

    @Test
    fun internetInTwoDays() {
        runPhrase("tts_internet.wav") { event ->
            assertEquals("Оплатить интернет", event.title)
            assertEquals(LocalDate.of(2026, 12, 17), event.date)
            assertNull(event.time)
        }
    }

    @Test
    fun groceriesChecklist() {
        runPhrase("tts_groceries.wav") { event ->
            assertEquals("Купить продукты", event.title)
            assertEquals("Покупки", event.category)
            assertEquals(listOf("Молоко", "Хлеб", "Яйца"), event.checklist)
        }
    }

    private fun runPhrase(name: String, expected: (EventParser.ParsedEvent) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val wav = instrumentation.context.assets.open(name)
            .use { it.readBytes() }
        val samples = parsePcm16MonoWav(wav)
        assertTrue("WAV пуст: $name", samples.size > 16_000)

        // GigaAM остаётся в памяти процесса (в sherpa-onnx 2.0.4 повторная
        // загрузка после release() зависает), поэтому каждый метод гоняем
        // отдельным `am instrument` в своём процессе.
        val recognizer = GigaAmSpeechRecognizer(instrumentation.targetContext)
        val started = System.currentTimeMillis()
        val recognized = recognizer.transcribePcm(samples)
        val duration = System.currentTimeMillis() - started
        val normalized = SpokenTextNormalizer.normalize(recognized).trim()
        Log.i(TAG, "$name in $duration ms: «$recognized» → «$normalized»")

        val event = EventParser.parse("", normalized, today)
        expected(event)
    }

    private fun parsePcm16MonoWav(bytes: ByteArray): ShortArray {
        require(bytes.size > 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") {
            "Не WAV-файл"
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var position = 12
        var channels = 1
        var bits = 16
        var dataOffset = -1
        var dataSize = 0
        while (position + 8 <= bytes.size) {
            val id = String(bytes, position, 4)
            val size = buffer.getInt(position + 4)
            if (id == "fmt ") {
                channels = buffer.getShort(position + 10).toInt()
                bits = buffer.getShort(position + 22).toInt()
            } else if (id == "data") {
                dataOffset = position + 8
                dataSize = minOf(size, bytes.size - dataOffset)
                break
            }
            position += 8 + size + (size and 1)
        }
        require(dataOffset >= 0) { "В WAV нет блока data" }
        require(channels == 1 && bits == 16) { "Ожидается моно PCM16" }
        val count = dataSize / 2
        val samples = ShortArray(count)
        for (index in 0 until count) {
            samples[index] = buffer.getShort(dataOffset + index * 2)
        }
        return samples
    }

    private companion object {
        const val TAG = "SnapTaskVoiceTest"
    }
}
