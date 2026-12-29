package com.snaptask.app.ocr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Постобработка выхода CTC-распознавателя PaddleOCR.
 * Индекс 0 — blank, остальные индексы сдвинуты на один относительно словаря.
 */
object CtcDecoder {

    data class Decoded(
        val text: String,
        val confidence: Float,
    )

    fun decode(
        probabilities: Array<FloatArray>,
        dictionary: List<String>,
    ): Decoded {
        if (probabilities.isEmpty()) return Decoded("", 0f)
        val result = StringBuilder()
        var previousIndex = -1
        var confidenceSum = 0f
        var emitted = 0

        for (row in probabilities) {
            if (row.isEmpty()) continue
            var bestIndex = 0
            var bestScore = row[0]
            for (i in 1 until row.size) {
                if (row[i] > bestScore) {
                    bestScore = row[i]
                    bestIndex = i
                }
            }
            if (bestIndex != 0 && bestIndex != previousIndex) {
                val char = dictionary.getOrNull(bestIndex - 1)
                if (!char.isNullOrEmpty()) {
                    result.append(char)
                    confidenceSum += bestScore
                    emitted++
                }
            }
            previousIndex = bestIndex
        }

        return Decoded(
            text = result.toString(),
            confidence = if (emitted == 0) 0f else confidenceSum / emitted,
        )
    }

    /**
     * Модели PaddleOCR обычно отдают softmax. Если экспорт вернул логиты,
     * приводим строку к вероятностям.
     */
    fun toProbabilities(row: FloatArray): FloatArray {
        var sum = 0f
        var maxValue = Float.NEGATIVE_INFINITY
        var minValue = Float.POSITIVE_INFINITY
        for (value in row) {
            sum += value
            if (value > maxValue) maxValue = value
            if (value < minValue) minValue = value
        }
        if (sum in 0.5f..1.5f && maxValue <= 1.001f && minValue >= -0.001f) return row

        val exp = FloatArray(row.size)
        var expSum = 0f
        for (i in row.indices) {
            val value = kotlin.math.exp((row[i] - maxValue).toDouble()).toFloat()
            exp[i] = value
            expSum += value
        }
        if (expSum <= 0f) return row
        for (i in exp.indices) exp[i] /= expSum
        return exp
    }
}

/** Результат детектора текста в координатах входного изображения модели. */
data class TextBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Детектор часто выделяет только середину букв и цифр. Для чтения возвращаем
 * поля до половины высоты строки, но не за середину зазора до соседней ячейки.
 * Исходную геометрию сохраняем для группировки строк и рукописного распознавания.
 */
internal fun TextBox.readingCrop(
    boxes: List<TextBox>, imageWidth: Int, imageHeight: Int, wide: Boolean = true,
): TextBox {
    val padding = min(height / 2, width / 4)
    val horizontal = when {
        !wide -> min(height / 4, padding)
        width > height * 4 -> height * 3 / 4
        else -> padding
    }
    var x0 = max(0, left - horizontal)
    var y0 = max(0, top - padding)
    var x1 = min(imageWidth, right + horizontal)
    var y1 = min(imageHeight, bottom + padding)
    for (other in boxes) {
        if (other.left < right && other.right > left) {
            if (other.bottom <= top) y0 = max(y0, top - (top - other.bottom) / 2)
            if (other.top >= bottom) y1 = min(y1, bottom + (other.top - bottom) / 2)
        }
        if (other.top < bottom && other.bottom > top) {
            if (other.right <= left) x0 = max(x0, left - (left - other.right) / 2)
            if (other.left >= right) x1 = min(x1, right + (other.left - right) / 2)
        }
    }
    return TextBox(x0, y0, x1, y1)
}

/**
 * DB-постпроцессор: бинаризация карты вероятностей, склейка соседних пикселей,
 * проверка средней уверенности и расширение рамок (по умолчанию без расширения —
 * «плотные» рамки лучше подходят для мелкого текста на скриншотах).
 */
object DbDetector {

    private const val DILATE_RADIUS = 1

    fun findBoxes(
        probability: Array<FloatArray>,
        validWidth: Int = probability.firstOrNull()?.size ?: 0,
        validHeight: Int = probability.size,
        threshold: Float = 0.3f,
        boxThreshold: Float = 0.45f,
        unclipRatio: Float = 1.0f,
        minArea: Int = 12,
    ): List<TextBox> {
        val height = min(probability.size, validHeight)
        if (height == 0) return emptyList()
        val width = min(probability[0].size, validWidth)
        if (width == 0) return emptyList()

        val mask = BooleanArray(width * height)
        for (y in 0 until height) {
            val row = probability[y]
            val offset = y * width
            for (x in 0 until width) {
                if (row[x] > threshold) mask[offset + x] = true
            }
        }

        val dilated = BooleanArray(mask.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!mask[y * width + x]) continue
                val fromY = max(0, y - DILATE_RADIUS)
                val toY = min(height - 1, y + DILATE_RADIUS)
                val fromX = max(0, x - DILATE_RADIUS)
                val toX = min(width - 1, x + DILATE_RADIUS)
                for (yy in fromY..toY) {
                    for (xx in fromX..toX) {
                        dilated[yy * width + xx] = true
                    }
                }
            }
        }

        // Clear a dilated pixel when it is queued. The original mask still holds the scores.
        val queue = IntArray(mask.size)
        val boxes = ArrayList<TextBox>()

        for (start in dilated.indices) {
            if (!dilated[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            dilated[start] = false

            var minX = start % width
            var maxX = minX
            var minY = start / width
            var maxY = minY
            var area = 0
            var scoreSum = 0f
            var scoreCount = 0

            while (head < tail) {
                val index = queue[head++]
                area++
                val x = index % width
                val y = index / width
                if (mask[index]) {
                    scoreSum += probability[y][x]
                    scoreCount++
                }
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                for (dy in -1..1) {
                    val yy = y + dy
                    if (yy !in 0 until height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val xx = x + dx
                        if (xx !in 0 until width) continue
                        val next = yy * width + xx
                        if (dilated[next]) {
                            dilated[next] = false
                            queue[tail++] = next
                        }
                    }
                }
            }

            val boxWidth = maxX - minX + 1
            val boxHeight = maxY - minY + 1
            if (area < minArea || boxWidth < 3 || boxHeight < 3) continue
            val score = if (scoreCount > 0) scoreSum / scoreCount else 0f
            if (score < boxThreshold) continue

            val distance = if (unclipRatio > 1f) {
                (boxWidth * boxHeight * (unclipRatio - 1f) / (2f * (boxWidth + boxHeight)))
            } else {
                0f
            }
            boxes += TextBox(
                left = (minX - distance).roundToInt().coerceIn(0, width - 1),
                top = (minY - distance).roundToInt().coerceIn(0, height - 1),
                right = (maxX + distance).roundToInt().coerceIn(0, width - 1),
                bottom = (maxY + distance).roundToInt().coerceIn(0, height - 1),
            )
        }

        return boxes.sortedWith(
            compareBy<TextBox> { it.top }
                .thenBy { it.left },
        )
    }
}
