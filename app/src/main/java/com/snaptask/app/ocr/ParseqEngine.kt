package com.snaptask.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ParseqResult(
    val text: String,
    val confidence: Float,
    val durationMs: Long,
)

/**
 * Лёгкий офлайн-распознаватель русской рукописи PARSeq-S (int8 ONNX):
 * encoder ViT-S + авторегрессионный decoder с одним refinement-проходом.
 * Запускается только как fallback, когда печатный PP-OCRv6 вернул мусор.
 */
@Singleton
class ParseqEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val environment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val sessionLock = Any()

    @Volatile
    private var encoder: OrtSession? = null

    @Volatile
    private var arStep: OrtSession? = null

    @Volatile
    private var refine: OrtSession? = null

    /** Освобождает ONNX-сессии PARSeq-S; при следующем вызове они пересоздадутся. */
    fun closeSessions() {
        synchronized(sessionLock) {
            val hadSessions = encoder != null || arStep != null || refine != null
            listOfNotNull(encoder, arStep, refine).forEach { session ->
                runCatching { session.close() }
            }
            encoder = null
            arStep = null
            refine = null
            if (hadSessions) Log.i(TAG, "PARSeq-S sessions released")
        }
    }

    private fun ensureEncoder(): OrtSession = synchronized(sessionLock) {
        encoder ?: createSession("parseq/encoder.onnx").also { encoder = it }
    }

    private fun ensureArStep(): OrtSession = synchronized(sessionLock) {
        arStep ?: createSession("parseq/ar_step.onnx").also { arStep = it }
    }

    private fun ensureRefine(): OrtSession = synchronized(sessionLock) {
        refine ?: createSession("parseq/refine.onnx").also { refine = it }
    }

    private val charset: String by lazy {
        context.assets.open("parseq/charset.txt").use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
    }

    private val posQueries: FloatArray by lazy {
        val bytes = context.assets.open("parseq/pos_queries.bin").use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    private val posQueryCount: Int
        get() = posQueries.size / EMBED_DIM

    fun recognizeLine(
        source: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): ParseqResult? = synchronized(sessionLock) {
        recognizeLineLocked(source, left, top, right, bottom)
    }

    private fun recognizeLineLocked(
        source: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): ParseqResult? {
        val started = System.currentTimeMillis()
        val boxWidth = right - left
        val boxHeight = bottom - top
        if (boxWidth <= 1 || boxHeight <= 1) return null

        val marginX = max(1, (boxWidth * 0.02f).roundToInt())
        val marginY = max(1, (boxHeight * 0.06f).roundToInt())
        val x = max(0, left - marginX)
        val y = max(0, top - marginY)
        val cropWidth = min(source.width, right + marginX) - x
        val cropHeight = min(source.height, bottom + marginY) - y
        if (cropWidth <= 1 || cropHeight <= 1) return null

        val crop = Bitmap.createBitmap(source, x, y, cropWidth, cropHeight)
        // Сильное уменьшение в один шаг даёт алиасинг (тонкие штрихи теряются),
        // поэтому сначала уменьшаем в 2 раза, пока размер заметно больше входа.
        var working = crop
        while (working.width > INPUT_WIDTH * 2 || working.height > INPUT_HEIGHT * 2) {
            val next = Bitmap.createScaledBitmap(
                working,
                max(1, working.width / 2),
                max(1, working.height / 2),
                true,
            )
            if (next !== working && working !== source) working.recycle()
            working = next
        }
        val scaled = Bitmap.createScaledBitmap(working, INPUT_WIDTH, INPUT_HEIGHT, true)
        if (scaled !== working && working !== source) working.recycle()

        val pixels = IntArray(INPUT_WIDTH * INPUT_HEIGHT)
        scaled.getPixels(pixels, 0, INPUT_WIDTH, 0, 0, INPUT_WIDTH, INPUT_HEIGHT)
        if (scaled !== source) scaled.recycle()

        val area = INPUT_WIDTH * INPUT_HEIGHT
        val data = FloatArray(3 * area)
        for (i in pixels.indices) {
            val color = pixels[i]
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF
            data[i] = (red / 255f - 0.5f) / 0.5f
            data[area + i] = (green / 255f - 0.5f) / 0.5f
            data[2 * area + i] = (blue / 255f - 0.5f) / 0.5f
        }

        val images = floatTensor(
            data,
            1,
            3,
            INPUT_HEIGHT.toLong(),
            INPUT_WIDTH.toLong(),
        )
        var encoded: OrtSession.Result? = null
        try {
            encoded = ensureEncoder().run(mapOf("images" to images))
            val memory = encoded.get("memory").orElseThrow() as OnnxTensor
            val target = greedyDecode(memory)
            val (rawText, confidence) = refineDecode(memory, target)
            val text = HandwritingText.normalizeLine(rawText)
            val duration = System.currentTimeMillis() - started
            Log.i(
                TAG,
                "PARSeq-S tokens=${target.size} conf=${"%.3f".format(confidence)} " +
                    "duration=${duration}ms",
            )
            return ParseqResult(text = text, confidence = confidence, durationMs = duration)
        } finally {
            runCatching { encoded?.close() }
            runCatching { images.close() }
        }
    }

    private fun greedyDecode(memory: OnnxTensor): IntArray {
        val maxSteps = min(MAX_LABEL_LENGTH + 1, posQueryCount)
        val ids = ArrayList<Int>(32)
        ids.add(BOS)
        var reachedEos = false

        for (step in 0 until maxSteps) {
            val length = ids.size
            if (length > posQueryCount) break
            val tgtIn = longTensor(ids, 1, length.toLong())
            val posContent = floatTensor(
                slicePositions(start = 0, rows = length - 1),
                1,
                (length - 1).toLong(),
                EMBED_DIM.toLong(),
            )
            val posQuery = floatTensor(
                slicePositions(start = length - 1, rows = 1),
                1,
                1,
                EMBED_DIM.toLong(),
            )
            try {
                ensureArStep().run(
                    mapOf(
                        "tgt_in" to tgtIn,
                        "memory" to memory,
                        "pos_content" to posContent,
                        "pos_query" to posQuery,
                    ),
                ).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val logits = result.get(0).value as Array<Array<FloatArray>>
                    val next = argmax(logits[0][0])
                    if (next == EOS) {
                        reachedEos = true
                    } else {
                        ids.add(next)
                    }
                }
            } finally {
                runCatching { tgtIn.close() }
                runCatching { posContent.close() }
                runCatching { posQuery.close() }
            }
            if (reachedEos) break
        }

        // Без EOS последний предсказанный токен используется только как цель
        // последней позиции и не подаётся на вход refinement-прохода.
        if (!reachedEos && ids.size > posQueryCount) {
            return ids.subList(0, posQueryCount).toIntArray()
        }
        return ids.toIntArray()
    }

    private fun refineDecode(memory: OnnxTensor, target: IntArray): Pair<String, Float> {
        val length = target.size
        val tgtIn = longTensor(target, 1, length.toLong())
        val posContent = floatTensor(
            slicePositions(start = 0, rows = length - 1),
            1,
            (length - 1).toLong(),
            EMBED_DIM.toLong(),
        )
        val posQueriesTensor = floatTensor(
            slicePositions(start = 0, rows = length),
            1,
            length.toLong(),
            EMBED_DIM.toLong(),
        )

        val paddingBias = FloatArray(length)
        var seenEos = false
        for (i in 0 until length) {
            if (target[i] == EOS) seenEos = true
            if (seenEos) paddingBias[i] = NEGATIVE_INFINITY_BIAS
        }
        val queryBias = FloatArray(length * length)
        for (i in 0 until length - 1) {
            queryBias[i * length + i + 1] = NEGATIVE_INFINITY_BIAS
        }
        val paddingTensor = floatTensor(paddingBias, 1, length.toLong())
        val queryTensor = floatTensor(queryBias, length.toLong(), length.toLong())

        try {
            ensureRefine().run(
                mapOf(
                    "tgt_in" to tgtIn,
                    "memory" to memory,
                    "pos_content" to posContent,
                    "pos_queries" to posQueriesTensor,
                    "padding_bias" to paddingTensor,
                    "query_bias" to queryTensor,
                ),
            ).use { result ->
                @Suppress("UNCHECKED_CAST")
                val logits = result.get(0).value as Array<Array<FloatArray>>
                return decodeRefined(logits[0])
            }
        } finally {
            runCatching { tgtIn.close() }
            runCatching { posContent.close() }
            runCatching { posQueriesTensor.close() }
            runCatching { paddingTensor.close() }
            runCatching { queryTensor.close() }
        }
    }

    private fun decodeRefined(rows: Array<FloatArray>): Pair<String, Float> {
        if (rows.isEmpty()) return "" to 0f
        val ids = IntArray(rows.size)
        val maxProbabilities = FloatArray(rows.size)
        for (i in rows.indices) {
            val row = rows[i]
            if (row.isEmpty()) continue
            var bestIndex = 0
            var bestValue = row[0]
            for (j in 1 until row.size) {
                if (row[j] > bestValue) {
                    bestValue = row[j]
                    bestIndex = j
                }
            }
            var expSum = 0.0
            for (value in row) {
                expSum += exp((value - bestValue).toDouble())
            }
            ids[i] = bestIndex
            maxProbabilities[i] = if (expSum > 0.0) (1.0 / expSum).toFloat() else 0f
        }

        var eosIndex = rows.size
        for (i in ids.indices) {
            if (ids[i] == EOS) {
                eosIndex = i
                break
            }
        }
        val confidenceEnd = min(eosIndex + 1, rows.size)
        var confidenceSum = 0f
        for (i in 0 until confidenceEnd) confidenceSum += maxProbabilities[i]
        val confidence = if (confidenceEnd > 0) confidenceSum / confidenceEnd else 0f

        val text = StringBuilder()
        for (i in 0 until eosIndex) {
            val id = ids[i]
            if (id in 1..charset.length) {
                text.append(charset[id - 1])
            }
        }
        return text.toString() to confidence
    }

    private fun argmax(row: FloatArray): Int {
        var bestIndex = 0
        var bestValue = row[0]
        for (i in 1 until row.size) {
            if (row[i] > bestValue) {
                bestValue = row[i]
                bestIndex = i
            }
        }
        return bestIndex
    }

    private fun slicePositions(start: Int, rows: Int): FloatArray {
        if (rows <= 0) return FloatArray(0)
        return posQueries.copyOfRange(start * EMBED_DIM, (start + rows) * EMBED_DIM)
    }

    private fun createSession(assetPath: String): OrtSession {
        val model = context.assets.open(assetPath).use { it.readBytes() }
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(4)
            setInterOpNumThreads(1)
        }
        return options.use { environment.createSession(model, it) }.also {
            Log.i(TAG, "Loaded $assetPath (${model.size / 1024} KiB)")
        }
    }

    private fun floatTensor(data: FloatArray, vararg shape: Long): OnnxTensor =
        OnnxTensor.createTensor(environment, directFloats(data), shape)

    private fun longTensor(data: List<Int>, vararg shape: Long): OnnxTensor {
        val buffer = ByteBuffer.allocateDirect(data.size * Long.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()
        for (value in data) buffer.put(value.toLong())
        buffer.rewind()
        return OnnxTensor.createTensor(environment, buffer, shape)
    }

    private fun longTensor(data: IntArray, vararg shape: Long): OnnxTensor {
        val buffer = ByteBuffer.allocateDirect(data.size * Long.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()
        for (value in data) buffer.put(value.toLong())
        buffer.rewind()
        return OnnxTensor.createTensor(environment, buffer, shape)
    }

    private fun directFloats(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                rewind()
            }

    private companion object {
        const val TAG = "SnapTaskParseq"
        const val INPUT_WIDTH = 512
        const val INPUT_HEIGHT = 48
        const val EMBED_DIM = 384
        const val MAX_LABEL_LENGTH = 100
        const val BOS = 233
        const val EOS = 0
        const val NEGATIVE_INFINITY_BIAS = -1e9f
    }
}
