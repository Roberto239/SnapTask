package com.snaptask.app.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrQualityTest {

    @Test
    fun `handwritten garbage triggers handwriting fallback`() {
        assertTrue(OcrQuality.needsFallback("/ e /\"\nи /////////"))
        assertTrue(
            OcrQuality.needsFallback(
                """
                тие
                /
                де
                /
                П
                Д
                /
                де
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun `meaningful printed and handwritten lines are accepted`() {
        assertFalse(
            OcrQuality.needsFallback(
                """
                29 декабря 15:00
                Концерт
                С собой паспорт
                """.trimIndent(),
            ),
        )
        assertFalse(
            OcrQuality.needsFallback(
                """
                15 декабря в 15:00
                345 кабинет, 4 этаж
                """.trimIndent(),
            ),
        )
        assertFalse(
            OcrQuality.needsFallback(
                """
                Приём у врача-стоматолога
                Стоматологическое отделение (пр. Ленина 82/123)
                Врач Маслянко М.А.
                Дата назначения: 14.12.2026 09:20
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun `quality score reflects share of meaningful lines`() {
        val good = OcrQuality.assess("Концерт\nС собой паспорт")
        assertEquals(2, good.meaningfulLines)
        assertEquals(2, good.totalLines)
        assertEquals(1f, good.score, 0.001f)

        val mixed = OcrQuality.assess("тие\n/\nП\nД")
        assertEquals(0, mixed.meaningfulLines)
        assertTrue(mixed.needsFallback)
    }

    @Test
    fun `low confidence or partly meaningless pp text triggers fallback check`() {
        val garbage = OcrQuality.assess("ддатр қо\nКонцрт\nооа")
        assertEquals(2, garbage.meaningfulLines)
        assertFalse(garbage.needsFallback)
        // Даже при score 0.67 низкая уверенность PP-OCR должна включать проверку PARSeq.
        assertTrue(OcrQuality.shouldTryFallback(garbage, 0.62f))
        assertTrue(OcrQuality.shouldTryFallback(garbage, 0.95f))

        val clean = OcrQuality.assess("29 декабря 15:00\nКонцерт\nС собой паспорт")
        assertFalse(OcrQuality.shouldTryFallback(clean, 0.97f))
        assertTrue(OcrQuality.shouldTryFallback(clean, 0.80f))
    }

    @Test
    fun `fallback replaces pp only when more meaningful or clearly more confident`() {
        val ppGarbage = OcrQuality.assess("ддатр қо\nКонцрт\nооа")
        val fbGood = OcrQuality.assess("29 декабря 15:00\nКонцерт\nС собой паспорт")
        assertTrue(OcrQuality.preferFallback(ppGarbage, 0.62f, fbGood, 0.98f))
        assertTrue(OcrQuality.preferFallback(ppGarbage, 0.95f, fbGood, 0.98f))

        val ppFew = OcrQuality.assess("тие\n/\nП\nД")
        assertTrue(OcrQuality.preferFallback(ppFew, 0.3f, fbGood, 0.9f))

        val ppPrinted = OcrQuality.assess("Приём у врача\nКабинет 345\n14.12.2026 09:20")
        val fbWeak = OcrQuality.assess("Приём у врача\nКабинет 345\n14.12.2026 09:20")
        assertFalse(OcrQuality.preferFallback(ppPrinted, 0.96f, fbWeak, 0.80f))
        assertFalse(OcrQuality.preferFallback(ppPrinted, 0.93f, fbWeak, 0.95f))
    }
}
