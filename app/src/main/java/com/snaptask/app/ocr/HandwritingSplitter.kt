package com.snaptask.app.ocr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Разбивает широкую рамку детектора на отдельные строки по горизонтальному
 * профилю «чернил». Нужно, когда детектор склеил две рукописные строки в одну
 * рамку: PARSeq-S не умеет читать несколько строк сразу.
 */
object HandwritingSplitter {

    data class Box(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /**
     * @param luminance яркости пикселей (0..255), построчно сверху вниз
     * @return прямоугольники строк в координатах входного региона;
     *         если строка одна — исходный прямоугольник целиком.
     */
    fun split(luminance: IntArray, width: Int, height: Int): List<Box> {
        val full = Box(0, 0, width, height)
        if (width < 24 || height < 16 || luminance.size < width * height) return listOf(full)

        val histogram = IntArray(256)
        val count = width * height
        for (i in 0 until count) {
            val value = luminance[i]
            if (value in 0..255) histogram[value]++
        }
        val low = percentile(histogram, count, 0.02f)
        val high = percentile(histogram, count, 0.90f)
        if (high - low < 45) return listOf(full)
        val inkThreshold = low + (high - low) * 0.45f

        val ink = BooleanArray(count)
        val rowInk = IntArray(height)
        for (y in 0 until height) {
            val offset = y * width
            var inkCount = 0
            for (x in 0 until width) {
                if (luminance[offset + x] < inkThreshold) {
                    ink[offset + x] = true
                    inkCount++
                }
            }
            rowInk[y] = inkCount
        }
        val maxRow = rowInk.maxOrNull() ?: 0
        if (maxRow < 4) return listOf(full)

        // «Ядро» строки — ряды с плотными чернилами; редкие выносные элементы
        // (хвосты букв, диакритика) в ядро не входят, поэтому соседние строки
        // не сливаются даже при маленьком просвете.
        val coreThreshold = max(2, (maxRow * 0.25f).roundToInt())
        val cores = ArrayList<Box>()
        var start = -1
        var last = -1
        for (y in 0 until height) {
            if (rowInk[y] >= coreThreshold) {
                if (start < 0) {
                    start = y
                } else if (y - last > 2) {
                    cores += Box(0, start, 0, last + 1)
                    start = y
                }
                last = y
            }
        }
        if (start >= 0) cores += Box(0, start, 0, last + 1)
        if (cores.size < 2) return listOf(full)
        if (cores.size > MAX_LINES_PER_BOX) return listOf(full)

        // Границы строк проводим по самой «пустой» строке между ядрами.
        // Разделяем, только если между ядрами действительно есть чистый
        // просвет. У наклонной однострочной надписи горизонтальная проекция
        // тоже даёт несколько горбов, но чернила в «долине» составляют заметную
        // долю от максимума (обычно 15–25%) — такую рамку резать нельзя.
        val cleanGapLimit = max(2, (maxRow * CLEAN_GAP_RATIO).roundToInt())
        val bounds = IntArray(cores.size + 1)
        bounds[0] = 0
        for (i in 0 until cores.size - 1) {
            val from = cores[i].bottom - 1
            val to = cores[i + 1].top
            var valley = from
            var best = rowInk[from]
            for (y in from + 1..to) {
                if (rowInk[y] < best) {
                    best = rowInk[y]
                    valley = y
                }
            }
            if (best > cleanGapLimit) return listOf(full)
            bounds[i + 1] = min(height - 1, max(bounds[i] + 1, valley + 1))
        }
        bounds[cores.size] = height

        val result = ArrayList<Box>(cores.size)
        val columnInk = IntArray(width)
        for (i in cores.indices) {
            val top = bounds[i]
            val bottom = bounds[i + 1]
            val bandHeight = bottom - top
            if (bandHeight < 4) continue

            columnInk.fill(0)
            for (y in top until bottom) {
                val offset = y * width
                for (x in 0 until width) {
                    if (ink[offset + x]) columnInk[x]++
                }
            }
            val minColumnInk = if (bandHeight >= 6) 2 else 1
            var minX = width
            var maxX = -1
            for (x in 0 until width) {
                if (columnInk[x] >= minColumnInk) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
            if (maxX - minX + 1 < 8) continue
            result += Box(minX, top, maxX + 1, bottom)
        }
        return if (result.size >= 2) result else listOf(full)
    }

    private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
        val target = (total * fraction).roundToInt().coerceAtLeast(1)
        var sum = 0
        for (value in histogram.indices) {
            sum += histogram[value]
            if (sum >= target) return value
        }
        return 255
    }

    private const val MAX_LINES_PER_BOX = 6

    /** Максимальная доля чернил в «долине» между строками от самого плотного ряда. */
    private const val CLEAN_GAP_RATIO = 0.10f
}
