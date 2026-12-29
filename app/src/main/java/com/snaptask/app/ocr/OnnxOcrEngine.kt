package com.snaptask.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    private suspend fun recognizeLocked(imagePath: String): OcrResult {
        val started = SystemClock.elapsedRealtime()
        val bitmap = PhotoStorage.decodePhoto(imagePath, MAX_IMAGE_SIDE) ?: return OcrResult.EMPTY
        try {
            val boxes = detect(bitmap)
            // All calls are serialized. Share the staging buffers of the largest crop for this frame.
            val scratch = floatBuffer(3 * MAX_RECOGNIZER_WIDTH * 48)
            val pixels = IntArray(MAX_RECOGNIZER_WIDTH * 48)
            val printed = boxes.map { box ->
                currentCoroutineContext().ensureActive()
                val crop = box.readingCrop(boxes, bitmap.width, bitmap.height)
                val line = recognizeBox(bitmap, box, crop, scratch, pixels)
                // A vertical border can look like a leading digit. Require a second read
                // from the image to confirm a calendar date, never just trim the digit.
                if (!RussianOcr.malformedDate(line.text)) return@map line
                val narrow = box.readingCrop(boxes, bitmap.width, bitmap.height, wide = false)
                if (narrow == crop) return@map line
                val retry = recognizeBox(bitmap, box, narrow, scratch, pixels)
                if (retry.confidence >= .80f && RussianOcr.confirmedDate(line.text, retry.text)) retry else line
            }
            val lines = retryUncertain(bitmap, printed).filter { it.text.isNotBlank() }
            val text = OcrLayout.document(lines, bitmap.height)
            val duration = SystemClock.elapsedRealtime() - started
            Log.i(TAG, "OCR boxes=${boxes.size} lines=${lines.size} duration=${duration}ms")
            return OcrResult(text, lines, averageConfidence(lines), duration)
        } finally {
            bitmap.recycle()
        }
    }

    private fun detect(bitmap: Bitmap): List<TextBox> {
        val input = buildDetectorInput(bitmap)
        return DbDetector.findBoxes(runDetector(input), input.scaledWidth, input.scaledHeight)
            .take(MAX_BOXES)
            .map { toSourceRect(it, input, bitmap) }
    }

    private fun createSession(assetPath: String): OrtSession {
        val model = context.assets.open(assetPath).use { it.readBytes() }
        val options = OrtSession.SessionOptions().apply {
            // The high-resolution detector runs once per image. Do not retain its peak arena.
            if (assetPath == "ocr/det.onnx") setCPUArenaAllocator(false)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(4)
            setInterOpNumThreads(1)
        }
        return options.use { environment.createSession(model, it) }.also {
            Log.i(TAG, "Loaded $assetPath in ${model.size / 1024} KiB")
        }
    }

    private fun buildDetectorInput(source: Bitmap): DetectorInput {
        // Увеличиваем разрешение узких скриншотов в пределах площади обычного кадра.
        val longSide = max(source.width, source.height).toFloat()
        val shortSide = min(source.width, source.height).toFloat()
        val limit = if (longSide / shortSide >= 1.8f) SCREEN_DETECTOR_SIDE else MAX_DETECTOR_SIDE
        val scale = min(1f, limit / longSide)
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
        val data = floatBuffer(3 * inputWidth * inputHeight)
        val area = inputWidth * inputHeight
        for (i in pixels.indices) {
            val color = pixels[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            // PaddleOCR работает с BGR и нормализацией ImageNet.
            data.put(i, (blue / 255f - 0.485f) / 0.229f)
            data.put(area + i, (green / 255f - 0.456f) / 0.224f)
            data.put(2 * area + i, (red / 255f - 0.406f) / 0.225f)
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
        OnnxTensor.createTensor(environment, input.data, shape).use { tensor ->
            ensureDetector().run(mapOf("x" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val value = result.get(0).value as Array<Array<Array<FloatArray>>>
                return value[0][0]
            }
        }
    }

    private fun recognizeBox(
        source: Bitmap,
        rect: TextBox,
        crop: TextBox,
        data: FloatBuffer,
        pixels: IntArray,
    ): OcrLine {
        val targetHeight = 48
        var targetWidth = (crop.width * targetHeight.toFloat() / crop.height)
            .roundToInt()
            .coerceIn(16, MAX_RECOGNIZER_WIDTH)
        targetWidth = ((targetWidth + 7) / 8) * 8
        val scaled = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        Canvas(scaled).drawBitmap(
            source, Rect(crop.left, crop.top, crop.right, crop.bottom),
            Rect(0, 0, targetWidth, targetHeight), Paint(Paint.FILTER_BITMAP_FLAG),
        )

        scaled.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
        scaled.recycle()

        // Правое нулевое поле после нормализации, как при обучении Paddle.
        // Без него модель часто теряет день месяца и последнюю цифру короткого времени.
        val inputWidth = max(MIN_RECOGNIZER_WIDTH, targetWidth)
        val area = inputWidth * targetHeight
        data.clear()
        data.limit(3 * area)
        if (inputWidth > targetWidth) {
            for (row in 0 until 3 * targetHeight) {
                for (x in targetWidth until inputWidth) data.put(row * inputWidth + x, 0f)
            }
        }
        for (i in 0 until targetHeight * targetWidth) {
            val color = pixels[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            val j = (i / targetWidth) * inputWidth + i % targetWidth
            data.put(j, (blue / 255f - 0.5f) / 0.5f)
            data.put(area + j, (green / 255f - 0.5f) / 0.5f)
            data.put(2 * area + j, (red / 255f - 0.5f) / 0.5f)
        }

        val shape = longArrayOf(1, 3, targetHeight.toLong(), inputWidth.toLong())
        OnnxTensor.createTensor(environment, data, shape).use { tensor ->
            ensureRecognizer().run(mapOf("x" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val output = result.get(0).value as Array<Array<FloatArray>>
                val probabilities = Array(output[0].size) { index ->
                    CtcDecoder.toProbabilities(output[0][index])
                }
                val decoded = CtcDecoder.decode(probabilities, dictionary)
                return OcrLine(decoded.text.trim(), decoded.confidence, rect)
            }
        }
    }

    private fun toSourceRect(box: TextBox, det: DetectorInput, source: Bitmap): TextBox {
        val left = (box.left / det.scaleX).roundToInt().coerceIn(0, source.width - 1)
        val top = (box.top / det.scaleY).roundToInt().coerceIn(0, source.height - 1)
        val right = ((box.right + 1) / det.scaleX).roundToInt().coerceIn(left + 1, source.width)
        val bottom = ((box.bottom + 1) / det.scaleY).roundToInt().coerceIn(top + 1, source.height)
        return TextBox(left, top, right, bottom)
    }

    /** Проверяем каждую сомнительную рамку отдельно: хороший печатный текст вокруг остаётся на месте. */
    private suspend fun retryUncertain(source: Bitmap, printed: List<OcrLine>): List<OcrLine> {
        val dense = printed.size >= 12 && printed.count { it.confidence > .9f } >= printed.size / 2
        // A notebook page has long lines. A busy poster/table has many short cells.
        val longLines = printed.count { it.box!!.width >= source.width * .42f }
        var budget = when {
            dense -> 4
            printed.size >= 12 && longLines < printed.size / 3 -> 6
            else -> MAX_HANDWRITING_BOXES
        }
        return printed.flatMap { line ->
            val box = requireNotNull(line.box)
            if (budget <= 0 || !OcrQuality.shouldRetry(line, dense, source.height)) return@flatMap listOf(line)
            val parts = splitIntoLines(source, box)
            if (parts.size > budget) return@flatMap listOf(line)
            val candidates = parts.mapNotNull { rect ->
                currentCoroutineContext().ensureActive()
                budget--
                val read = try {
                    parseqEngine.recognizeLine(source, rect.left, rect.top, rect.right, rect.bottom)
                } catch (e: Exception) {
                    Log.w(TAG, "PARSeq-S failed", e)
                    budget = 0
                    null
                } ?: return@mapNotNull null
                if (read.confidence < MIN_HANDWRITING_CONFIDENCE || !HandwritingText.isPlausibleText(read.text)) {
                    return@mapNotNull null
                }
                OcrLine(read.text.trim(), read.confidence, rect)
            }
            val useRetry = OcrQuality.preferFallback(
                OcrQuality.assess(line.text), line.confidence,
                OcrQuality.assess(candidates.joinToString("\n") { it.text }), averageConfidence(candidates),
            )
            val protectDigits = line.confidence >= .80f &&
                RussianOcr.losesNumbers(line.text, candidates.joinToString(" ") { it.text })
            if (useRetry && !protectDigits) candidates else listOf(line)
        }
    }

    private fun splitIntoLines(source: Bitmap, rect: TextBox): List<TextBox> {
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
            TextBox(
                left = rect.left + part.left,
                top = rect.top + part.top,
                right = rect.left + part.right,
                bottom = rect.top + part.bottom,
            )
        }
    }

    private fun averageConfidence(lines: List<OcrLine>): Float =
        if (lines.isEmpty()) 0f else lines.map { it.confidence }.average().toFloat()

    private fun floatBuffer(size: Int): FloatBuffer =
        ByteBuffer.allocateDirect(size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    private data class DetectorInput(
        val data: FloatBuffer,
        val width: Int,
        val height: Int,
        val scaledWidth: Int,
        val scaledHeight: Int,
        val scaleX: Float,
        val scaleY: Float,
    )

    private companion object {
        const val TAG = "SnapTaskOcr"
        const val DICTIONARY_SIZE = 850
        const val MAX_IMAGE_SIDE = 1600
        const val MAX_DETECTOR_SIDE = 960f
        const val SCREEN_DETECTOR_SIDE = 1280f
        const val MAX_BOXES = 144
        const val MIN_RECOGNIZER_WIDTH = 256
        const val MAX_RECOGNIZER_WIDTH = 1280
        const val MAX_HANDWRITING_BOXES = 20
        const val MIN_HANDWRITING_CONFIDENCE = 0.55f
        const val MAX_SPLIT_PIXELS = 1_500_000L
    }
}
