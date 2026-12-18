package com.snaptask.app.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingTextTest {

    @Test
    fun `normalizes handwritten cabinet line from parseq`() {
        assertEquals("345 кабинет, 4 этаж", HandwritingText.normalizeLine("3 45 Кабинет (4 этат"))
        assertEquals("345 кабинет, 4 этаж", HandwritingText.normalizeLine("3.45 Кабинет (4 этат"))
        assertEquals("345 кабинет, 4 этаж", HandwritingText.normalizeLine("3 45 кабинет / 4 этаж"))
        assertEquals("345 кабинет, 4 этаж", HandwritingText.normalizeLine("345 кабинет, 4 этат"))
    }

    @Test
    fun `keeps handwritten date line unchanged`() {
        assertEquals("15 декабря в 15:00", HandwritingText.normalizeLine("15 декабря в 15:00"))
    }

    @Test
    fun `restores missing colon in compact time after date`() {
        assertEquals("29 декабря 15:00", HandwritingText.normalizeLine("29 декабря 1500"))
        assertEquals("29 декабря в 9:30", HandwritingText.normalizeLine("29 декабря в 930"))
        assertEquals("29.12.2026 15:00", HandwritingText.normalizeLine("29.12.2026 1500"))
        assertEquals("6 января 11:30", HandwritingText.normalizeLine("6 января 11:30"))
        assertEquals("15 декабря в 15:00", HandwritingText.normalizeLine("15 декабря в 15:00"))
        // Некорректное время и обычные числа не трогаем.
        assertEquals("29 декабря 2599", HandwritingText.normalizeLine("29 декабря 2599"))
        assertEquals("кабинет 345", HandwritingText.normalizeLine("кабинет 345"))
    }

    @Test
    fun `plausibility filter rejects garbage and accepts real lines`() {
        assertFalse(HandwritingText.isPlausibleText("/ e /\""))
        assertFalse(HandwritingText.isPlausibleText("и /////////"))
        assertFalse(HandwritingText.isPlausibleText("тие"))
        assertTrue(HandwritingText.isPlausibleText("15 декабря в 15:00"))
        assertTrue(HandwritingText.isPlausibleText("3 45 Кабинет (4 этат"))
        assertTrue(HandwritingText.isPlausibleText("301 кабинет"))
    }
}
