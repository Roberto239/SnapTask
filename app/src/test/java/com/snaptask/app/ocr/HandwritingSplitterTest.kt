package com.snaptask.app.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class HandwritingSplitterTest {

    @Test
    fun `splits merged two-line box at the blank valley`() {
        val width = 200
        val height = 100
        val lum = IntArray(width * height) { 230 }

        fun ink(row: Int, fromX: Int, toX: Int) {
            for (x in fromX until toX) lum[row * width + x] = 40
        }

        // Первая строка: плотное ядро + редкие выносные элементы.
        for (y in 20..42) ink(y, 20, 180)
        for (y in 12..19) ink(y, 30, 40)
        for (y in 43..48) ink(y, 60, 62)
        // Вторая строка.
        for (y in 62..84) ink(y, 10, 190)

        val parts = HandwritingSplitter.split(lum, width, height)

        assertEquals(2, parts.size)
        val first = parts[0]
        val second = parts[1]
        assertEquals(0, first.top)
        assertEquals(50, first.bottom)
        assertEquals(20, first.left)
        assertEquals(180, first.right)
        assertEquals(50, second.top)
        assertEquals(100, second.bottom)
        assertEquals(10, second.left)
        assertEquals(190, second.right)
    }

    @Test
    fun `keeps single line box intact`() {
        val width = 200
        val height = 60
        val lum = IntArray(width * height) { 230 }
        for (y in 15..40) {
            for (x in 15..185) lum[y * width + x] = 40
        }
        for (y in 8..14) {
            for (x in 30..35) lum[y * width + x] = 40
        }

        val parts = HandwritingSplitter.split(lum, width, height)

        assertEquals(1, parts.size)
        assertEquals(0, parts[0].left)
        assertEquals(0, parts[0].top)
        assertEquals(width, parts[0].right)
        assertEquals(height, parts[0].bottom)
    }

    @Test
    fun `keeps tilted single line with shallow valley intact`() {
        val width = 240
        val height = 60
        val lum = IntArray(width * height) { 230 }

        fun ink(row: Int, fromX: Int, toX: Int) {
            for (x in fromX until toX) lum[row * width + x] = 40
        }

        // Наклонная строка: верхний правый и нижний левый участки, соединённые
        // тонким штрихом. Проекция на ось Y даёт два горба и «долину» ~20%.
        for (y in 8..22) ink(y, 120, 230)
        for (y in 23..32) ink(y, 170, 190)
        for (y in 33..47) ink(y, 10, 120)

        val parts = HandwritingSplitter.split(lum, width, height)

        assertEquals(1, parts.size)
        assertEquals(0, parts[0].left)
        assertEquals(0, parts[0].top)
        assertEquals(width, parts[0].right)
        assertEquals(height, parts[0].bottom)
    }

    @Test
    fun `does not split low-contrast region`() {
        val width = 120
        val height = 80
        val lum = IntArray(width * height) { 128 }

        val parts = HandwritingSplitter.split(lum, width, height)

        assertEquals(1, parts.size)
        assertEquals(120, parts[0].width)
        assertEquals(80, parts[0].height)
    }
}
