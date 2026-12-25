package com.snaptask.app.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPostProcessingTest {
    @Test
    fun `reading crop recovers clipped digits and stays inside the image`() {
        val line = TextBox(96, 304, 571, 333)
        assertEquals(TextBox(82, 290, 585, 347), line.readingCrop(listOf(line), 1200, 800))
        val edge = TextBox(1, 0, 98, 19)
        assertEquals(TextBox(0, 0, 100, 20), edge.readingCrop(listOf(edge), 100, 20))
    }

    @Test
    fun `reading crop shares the gap with adjacent rows and columns`() {
        val line = TextBox(40, 30, 160, 50)
        val grid = listOf(
            line, TextBox(40, 0, 150, 25), TextBox(90, 56, 160, 76),
            TextBox(5, 28, 36, 48), TextBox(160, 32, 180, 51),
        )
        assertEquals(TextBox(38, 28, 160, 53), line.readingCrop(grid, 200, 80))
    }


    @Test
    fun `ctc collapses repeats and skips blank`() {
        val dictionary = listOf("А", "Б", " ")
        val rows = arrayOf(
            floatArrayOf(0.9f, 0.1f, 0f, 0f),
            floatArrayOf(0.1f, 0.8f, 0.1f, 0f),
            floatArrayOf(0.1f, 0.8f, 0.1f, 0f),
            floatArrayOf(0.8f, 0.1f, 0.1f, 0f),
            floatArrayOf(0.1f, 0.1f, 0.8f, 0f),
        )

        val decoded = CtcDecoder.decode(rows, dictionary)

        assertEquals("АБ", decoded.text)
        assertTrue(decoded.confidence > 0.7f)
    }

    @Test
    fun `ctc maps space character`() {
        val dictionary = listOf("А", "Б", " ")
        val rows = arrayOf(
            floatArrayOf(0.1f, 0.8f, 0.1f, 0f),
            floatArrayOf(0.1f, 0.1f, 0.1f, 0.8f),
            floatArrayOf(0.1f, 0.8f, 0.1f, 0f),
        )

        assertEquals("А А", CtcDecoder.decode(rows, dictionary).text)
    }

    @Test
    fun `ctc converts logits to probabilities`() {
        val logits = floatArrayOf(1f, 5f, 2f)
        val probabilities = CtcDecoder.toProbabilities(logits)

        assertEquals(1f, probabilities.sum(), 0.001f)
        assertEquals(1, probabilities.indices.maxByOrNull { probabilities[it] })
    }

    @Test
    fun `db detector finds separate text lines`() {
        val width = 60
        val height = 30
        val probability = Array(height) { y ->
            FloatArray(width) { x ->
                val first = x in 4..30 && y in 3..9
                val second = x in 8..44 && y in 18..24
                if (first || second) 0.95f else 0.01f
            }
        }

        val boxes = DbDetector.findBoxes(probability)

        assertEquals(2, boxes.size)
        assertTrue(boxes[0].top < boxes[1].top)
        assertTrue(boxes[0].width > 20)
        assertTrue(boxes[1].width > 30)
    }

    @Test
    fun `db detector ignores tiny noise`() {
        val probability = Array(20) { FloatArray(20) { 0.01f } }
        probability[5][5] = 0.9f

        assertTrue(DbDetector.findBoxes(probability).isEmpty())
    }

    @Test
    fun `db detector keeps very wide single line text`() {
        val width = 150
        val height = 30
        val probability = Array(height) { y ->
            FloatArray(width) { x ->
                if (x in 4..148 && y in 12..14) 0.93f else 0.01f
            }
        }

        val boxes = DbDetector.findBoxes(probability, validWidth = width, validHeight = height)

        assertEquals(1, boxes.size)
        assertTrue(boxes[0].width > 100)
    }

    @Test
    fun `db detector filters low confidence components and padding area`() {
        val width = 80
        val height = 40
        val probability = Array(height) { y ->
            FloatArray(width) { x ->
                when {
                    x in 5..15 && y in 5..10 -> 0.35f
                    x in 22..40 && y in 20..25 -> 0.95f
                    x in 50..70 && y in 5..10 -> 0.95f
                    else -> 0.01f
                }
            }
        }

        val boxes = DbDetector.findBoxes(probability, validWidth = 42, validHeight = height)

        assertEquals(1, boxes.size)
        assertTrue(boxes[0].left in 20..23)
        assertTrue(boxes[0].top in 18..21)
        assertTrue(boxes[0].right <= 42)
    }
}
