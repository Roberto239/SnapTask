package com.snaptask.app.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.inferenceWindow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет production-путь повторного голосового ввода: модель загружается один
 * раз и остаётся в памяти, а несколько последовательных распознаваний в одном
 * процессе не пересоздают `OfflineRecognizer` (в sherpa-onnx 2.0.4 повторное
 * создание после release() зависает).
 */
@RunWith(AndroidJUnit4::class)
class GigaAmRepeatInstrumentedTest {
    @get:Rule val foreground = inferenceWindow()

    @Test
    fun threeSequentialTranscriptions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val recognizer = GigaAmSpeechRecognizer(instrumentation.targetContext)
        val cases = listOf(
            "tts_call_mom.wav" to "позвонить",
            "tts_training.wav" to "тренировка",
            "tts_groceries.wav" to "продукты",
        )
        cases.forEachIndexed { index, (name, expected) ->
            val samples = parsePcm16MonoWav(
                instrumentation.context.assets.open(name).use { it.readBytes() },
            )
            val started = System.currentTimeMillis()
            val text = recognizer.transcribePcm(samples)
            Log.i(TAG, "call $index ($name) in ${System.currentTimeMillis() - started} ms: «$text»")
            assertTrue("пустой результат для $name", text.isNotBlank())
            assertTrue("нет «$expected» в «$text»", text.contains(expected, ignoreCase = true))
        }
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
        const val TAG = "SnapTaskVoiceRepeat"
    }
}
