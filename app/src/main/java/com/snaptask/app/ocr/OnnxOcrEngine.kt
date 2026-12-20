package com.snaptask.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.di.ApplicationScope
import com.snaptask.app.domain.IdleModelUnloader
import com.snaptask.app.domain.ModelMemory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Офлайн-OCR на PaddleOCR PP-OCRv6 Mobile:
 * детектор текста + компактный кириллический распознаватель в ONNX Runtime.
 * ONNX-сессии OCR и PARSeq-S освобождаются после простоя и при нехватке памяти.
 */
@Singleton
class OnnxOcrEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val parseqEngine: ParseqEngine,
    @ApplicationScope private val scope: CoroutineScope,
) : OcrEngine {

    private val mutex = Mutex()

    private val environment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    @Volatile
    private var detSession: OrtSession? = null

    @Volatile
    private var recSession: OrtSession? = null

    private val unloader = IdleModelUnloader(scope, ModelMemory.IDLE_TIMEOUT_MS) { token, forced ->
        if (!forced) Log.i(TAG, "OCR sessions idle for ${ModelMemory.IDLE_TIMEOUT_MS / 1000}s")
        requestRelease(token, forced)
    }

    override fun release(reason: String) {
        Log.i(TAG, "Release OCR sessions requested ($reason)")
        unloader.releaseNow()
    }

    private fun requestRelease(token: Long, forced: Boolean) {
        scope.launch {
            mutex.withLock {
                if (!forced && !unloader.isCurrent(token)) return@withLock
                closeSessionsLocked()
            }
        }
    }

    private fun closeSessionsLocked() {
        unloader.cancel()
        val hadSessions = detSession != null || recSession != null
        detSession?.let { runCatching { it.close() } }
        recSession?.let { runCatching { it.close() } }
        detSession = null
        recSession = null
        if (hadSessions) Log.i(TAG, "OCR sessions released")
        parseqEngine.closeSessions()
    }

    private fun ensureDetector(): OrtSession =
        detSession ?: createSession("ocr/det.onnx").also { detSession = it }

    private fun ensureRecognizer(): OrtSession =
        recSession ?: createSession("ocr/rec_cyrillic.onnx").also { recSession = it }

    private val dictionary: List<String> by lazy {
        val chars = context.assets.open("ocr/dict.txt")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readLines() }
            .toMutableList()
        // PaddleOCR добавляет пробел отдельным классом после словаря.
        if (chars.size == DICTIONARY_SIZE) chars += " "
        chars
    }

    override suspend fun recognize(imagePath: String): OcrResult = withContext(Dispatchers.Default) {
        mutex.withLock {
            unloader.cancel()
            try {
                recognizeLocked(imagePath)
            } finally {
                if (detSession != null || recSession != null) unloader.touch()
            }
        }
    }

    private fun recognizeLocked(imagePath: String): OcrResult {
            val started = System.currentTimeMillis()
            val bitmap = PhotoStorage.decodePhoto(imagePath, MAX_IMAGE_SIDE)
                ?: return OcrResult.EMPTY

            return try {
                val detInput = buildDetectorInput(bitmap)
                val probability = runDetector(detInput)
                val modelBoxes = DbDetector.findBoxes(
                    probability = probability,
                    validWidth = detInput.scaledWidth,
                    validHeight = detInput.scaledHeight,
                )
                Log.i(
                    TAG,
                    "Detect source=${bitmap.width}x${bitmap.height} boxes=${modelBoxes.size}",
                )
                if (modelBoxes.isEmpty()) {
                    return OcrResult(
                        text = "",
                        lines = emptyList(),
                        confidence = 0f,
                        durationMs = System.currentTimeMillis() - started,
                    )
                }

                val recognized = modelBoxes.mapNotNull { box ->
                    recognizeBox(bitmap, box, detInput)
                }
                var lines = buildRows(recognized).filter { it.text.isNotBlank() }
                var engineName = "PP-OCRv6"
                val ppText = lines.joinToString("\n") { it.text }
                val ppQuality = OcrQuality.assess(ppText)
                val ppConfidence = averageConfidence(lines)
                // Запускаем PARSeq не только на явном мусоре, но и когда PP-OCR
                // сомневается (часть строк неосмысленна или низкая уверенность).
                if (OcrQuality.shouldTryFallback(ppQuality, ppConfidence)) {
                    val fallback = recognizeHandwriting(bitmap, modelBoxes, detInput)
                    if (fallback.isNotEmpty()) {
                        val fallbackText = fallback.joinToString("\n") { it.text }
                        val fallbackQuality = OcrQuality.assess(fallbackText)
                        val fallbackConfidence = averageConfidence(fallback)
                        // Меняем результат, только если рукопись не хуже по осмысленным
                        // строкам и заметно увереннее — иначе сохраняем хороший печатный текст.
                        if (OcrQuality.preferFallback(ppQuality, ppConfidence, fallbackQuality, fallbackConfidence)) {
                            lines = fallback
                            engineName = "PARSeq-S"
                        }
                    }
                }
                val finalText = lines.joinToString("\n") { it.text }
                val duration = System.currentTimeMillis() - started
                val finalConfidence = averageConfidence(lines)
                Log.i(
                    TAG,
                    "OCR engine=$engineName lines=${lines.size} " +
                        "meaningful=${OcrQuality.assess(finalText).meaningfulLines}/${lines.size} " +
                        "ppScore=${"%.2f".format(ppQuality.score)} ppConf=${"%.2f".format(ppConfidence)} " +
                        "conf=${"%.2f".format(finalConfidence)} duration=${duration}ms",
                )

                OcrResult(
                    text = finalText,
                    lines = lines,
                    confidence = finalConfidence,
                    durationMs = duration,
                )
            } catch (e: Exception) {
                Log.e(TAG, "OCR failed", e)
                throw e
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
    }

    private fun createSession(assetPath: String): OrtSession {
        val model = context.assets.open(assetPath).use { it.readBytes() }
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(4)
            setInterOpNumThreads(1)
        }
        return environment.createSession(model, options).also {
            Log.i(TAG, "Loaded $assetPath in ${model.size / 1024} KiB")
        }
    }

    private fun buildDetectorInput(source: Bitmap): DetectorInput {
        val scale = min(1f, MAX_DETECTOR_SIDE / max(source.width, source.height).toFloat())
        val scaledWidth = max(32, (source.width * scale).roundToInt())
        val scaledHeight = max(32, (source.height * scale).roundToInt())
        val inputWidth = ((scaledWidth + 31) / 32) * 32
        val inputHeight = ((scaledHeight + 31) / 32) * 32

        val input = Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888)
        Canvas(input).apply {
            drawColor(Color.BLACK)
            drawBitmap(
                source,
                Rect(0, 0, source.width, source.height),
                RectF(0f, 0f, scaledWidth.toFloat(), scaledHeight.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
            )
        }

        val pixels = IntArray(inputWidth * inputHeight)
        input.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)
        val data = FloatArray(3 * inputWidth * inputHeight)
        val area = inputWidth * inputHeight
        for (i in pixels.indices) {
            val color = pixels[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            // PaddleOCR работает с BGR и нормализацией ImageNet.
            data[i] = (blue / 255f - 0.485f) / 0.229f
            data[area + i] = (green / 255f - 0.456f) / 0.224f
            data[2 * area + i] = (red / 255f - 0.406f) / 0.225f
        }
        input.recycle()

        return DetectorInput(
            data = data,
            width = inputWidth,
            height = inputHeight,
            scaledWidth = scaledWidth,
            scaledHeight = scaledHeight,
            scaleX = scaledWidth.toFloat() / source.width,
            scaleY = scaledHeight.toFloat() / source.height,
        )
    }

    private fun runDetector(input: DetectorInput): Array<FloatArray> {
        val shape = longArrayOf(1, 3, input.height.toLong(), input.width.toLong())
        OnnxTensor.createTensor(environment, directFloats(input.data), shape).use { tensor ->
            ensureDetector().run(mapOf("x" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val value = result.get(0).value as Array<Array<Array<FloatArray>>>
                return Array(input.height) { y ->
                    FloatArray(input.width) { x -> value[0][0][y][x] }
                }
            }
        }
    }

    private fun recognizeBox(
        source: Bitmap,
        box: TextBox,
        det: DetectorInput,
    ): RecognizedLine? {
        val rect = toSourceRect(box, det, source)
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom

        val marginX = ((right - left) * 0.02f).roundToInt().coerceAtLeast(1)
        val marginY = ((bottom - top) * 0.06f).roundToInt().coerceAtLeast(1)
        val x = (left - marginX).coerceIn(0, source.width - 1)
        val y = (top - marginY).coerceIn(0, source.height - 1)
        val cropWidth = (right + marginX).coerceIn(x + 1, source.width) - x
        val cropHeight = (bottom + marginY).coerceIn(y + 1, source.height) - y

        val crop = Bitmap.createBitmap(source, x, y, cropWidth, cropHeight)
        val targetHeight = 48
        var targetWidth = (cropWidth * targetHeight.toFloat() / cropHeight)
            .roundToInt()
            .coerceIn(16, MAX_RECOGNIZER_WIDTH)
        targetWidth = ((targetWidth + 7) / 8) * 8
        val scaled = Bitmap.createScaledBitmap(crop, targetWidth, targetHeight, true)
        if (scaled !== crop) crop.recycle()

        val pixels = IntArray(targetWidth * targetHeight)
        scaled.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
        scaled.recycle()

        val data = FloatArray(3 * targetWidth * targetHeight)
        val area = targetWidth * targetHeight
        for (i in pixels.indices) {
            val color = pixels[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            data[i] = (blue / 255f - 0.5f) / 0.5f
            data[area + i] = (green / 255f - 0.5f) / 0.5f
            data[2 * area + i] = (red / 255f - 0.5f) / 0.5f
        }

        val shape = longArrayOf(1, 3, targetHeight.toLong(), targetWidth.toLong())
        OnnxTensor.createTensor(environment, directFloats(data), shape).use { tensor ->
            ensureRecognizer().run(mapOf("x" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val output = result.get(0).value as Array<Array<FloatArray>>
                if (output.isEmpty()) return null
                val probabilities = Array(output[0].size) { index ->
                    CtcDecoder.toProbabilities(output[0][index])
                }
                val decoded = CtcDecoder.decode(probabilities, dictionary)
                if (decoded.text.isBlank()) return null
                return RecognizedLine(
                    text = decoded.text,
                    confidence = decoded.confidence,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                )
            }
        }
    }

    private fun toSourceRect(box: TextBox, det: DetectorInput, source: Bitmap): SourceRect {
        val left = (box.left / det.scaleX).roundToInt().coerceIn(0, source.width - 1)
        val top = (box.top / det.scaleY).roundToInt().coerceIn(0, source.height - 1)
        val right = ((box.right + 1) / det.scaleX).roundToInt().coerceIn(left + 1, source.width)
        val bottom = ((box.bottom + 1) / det.scaleY).roundToInt().coerceIn(top + 1, source.height)
        return SourceRect(left, top, right, bottom)
    }

    /**
     * Рукописный fallback: берём только вытянутые по горизонтали рамки
     * (формулы и вертикальные надписи отсекаются) и распознаём каждую строку
     * отдельно, потому что PARSeq-S плохо читает склеенные строки.
     */
    private fun recognizeHandwriting(
        source: Bitmap,
        boxes: List<TextBox>,
        det: DetectorInput,
    ): List<OcrLine> {
        val wideBoxes = boxes
            .map { toSourceRect(it, det, source) }
            .filter { rect ->
                val width = rect.right - rect.left
                val height = rect.bottom - rect.top
                width >= 24 && height >= 10 && width.toFloat() / height >= 0.75f
            }
            .sortedWith(compareBy<SourceRect> { it.top }.thenBy { it.left })
        if (wideBoxes.isEmpty()) return emptyList()

        // Детектор иногда склеивает соседние рукописные строки в одну рамку.
        // Разбиваем такие рамки на строки по профилю чернил и читаем по одной.
        val candidates = ArrayList<SourceRect>()
        for (box in wideBoxes) {
            candidates += splitIntoLines(source, box)
            if (candidates.size >= MAX_HANDWRITING_BOXES) break
        }
        val linesToRead = candidates.take(MAX_HANDWRITING_BOXES)
        val matched = ArrayList<RecognizedLine>()
        for (rect in linesToRead) {
            val result = try {
                parseqEngine.recognizeLine(
                    source = source,
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                )
            } catch (e: Exception) {
                Log.e(TAG, "PARSeq-S failed", e)
                null
            }
            if (result == null) continue
            val text = result.text.trim()
            if (text.isBlank() || result.confidence < MIN_HANDWRITING_CONFIDENCE) continue
            if (!HandwritingText.isPlausibleText(text)) continue
            matched += RecognizedLine(
                text = text,
                confidence = result.confidence,
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
            )
        }
        Log.i(
            TAG,
            "Handwriting fallback wide=${wideBoxes.size} lines=${linesToRead.size} accepted=${matched.size}",
        )
        return buildRows(matched).filter { it.text.isNotBlank() }
    }

    private fun splitIntoLines(source: Bitmap, rect: SourceRect): List<SourceRect> {
        val width = rect.right - rect.left
        val height = rect.bottom - rect.top
        if (width < 24 || height < 16 || width.toLong() * height > MAX_SPLIT_PIXELS) {
            return listOf(rect)
        }
        val pixels = IntArray(width * height)
        try {
            source.getPixels(pixels, 0, width, rect.left, rect.top, width, height)
        } catch (e: Exception) {
            Log.w(TAG, "Line split failed", e)
            return listOf(rect)
        }
        val luminance = IntArray(pixels.size)
        for (i in pixels.indices) {
            val color = pixels[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            luminance[i] = (red * 299 + green * 587 + blue * 114) / 1000
        }
        val parts = HandwritingSplitter.split(luminance, width, height)
        if (parts.size <= 1) return listOf(rect)
        return parts.map { part ->
            SourceRect(
                left = rect.left + part.left,
                top = rect.top + part.top,
                right = rect.left + part.right,
                bottom = rect.top + part.bottom,
            )
        }
    }

    /**
     * Склеивает отдельные рамки, попавшие на одну визуальную строку:
     * слева направо через пробел. Так строки читаются в естественном порядке.
     */
    private fun buildRows(items: List<RecognizedLine>): List<OcrLine> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedBy { (it.top + it.bottom) / 2f }
        val rows = ArrayList<TextRow>()
        for (item in sorted) {
            val height = max(1, item.bottom - item.top)
            var placed = false
            for (row in rows) {
                val overlap = min(item.bottom, row.bottom) - max(item.top, row.top)
                if (overlap > 0.45f * min(height, row.height)) {
                    row.items += item
                    row.top = min(row.top, item.top)
                    row.bottom = max(row.bottom, item.bottom)
                    row.height = max(row.height, height)
                    placed = true
                    break
                }
            }
            if (!placed) {
                rows += TextRow(item.top, item.bottom, height, mutableListOf(item))
            }
        }
        return rows
            .sortedBy { (it.top + it.bottom) / 2f }
            .map { row ->
                val parts = row.items.sortedBy { it.left }
                OcrLine(
                    text = parts.joinToString(" ") { it.text.trim() }.trim(),
                    confidence = parts.map { it.confidence }.average().toFloat(),
                )
            }
            .filter { it.text.isNotBlank() }
    }

    private fun averageConfidence(lines: List<OcrLine>): Float =
        if (lines.isEmpty()) 0f else lines.map { it.confidence }.average().toFloat()

    private fun directFloats(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                rewind()
            }

    private data class DetectorInput(
        val data: FloatArray,
        val width: Int,
        val height: Int,
        val scaledWidth: Int,
        val scaledHeight: Int,
        val scaleX: Float,
        val scaleY: Float,
    )

    private data class SourceRect(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

    private data class RecognizedLine(
        val text: String,
        val confidence: Float,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

    private data class TextRow(
        var top: Int,
        var bottom: Int,
        var height: Int,
        val items: MutableList<RecognizedLine>,
    )

    private companion object {
        const val TAG = "SnapTaskOcr"
        const val DICTIONARY_SIZE = 850
        const val MAX_IMAGE_SIDE = 1600
        const val MAX_DETECTOR_SIDE = 960f
        const val MAX_RECOGNIZER_WIDTH = 1280
        const val MAX_HANDWRITING_BOXES = 20
        const val MIN_HANDWRITING_CONFIDENCE = 0.55f
        const val MAX_SPLIT_PIXELS = 1_500_000L
    }
}
