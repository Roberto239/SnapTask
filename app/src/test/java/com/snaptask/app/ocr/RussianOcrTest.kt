package com.snaptask.app.ocr

import org.junit.Assert.*
import org.junit.Test

class RussianOcrTest {
    @Test fun requireSecondReadOfTheSameValidDate() {
        assertTrue(RussianOcr.confirmedDate("101.07.2021г", "01.07.2021 г."))
        assertFalse(RussianOcr.confirmedDate("101.07.2021", "09.07.2021"))
        assertFalse(RussianOcr.confirmedDate("131.02.2026", "31.02.2026"))
    }

    @Test fun repairsOnlyVisuallyEquivalentGlyphs() {
        assertEquals("Встреча в Москве, Офис 304", RussianOcr.repair("Вcтpeча в Моcквe, Oфис 3О4"))
        val intact = "Zoom OpenAI QR QВКX 2А codeB77 15O руб. GO:OO"
        assertEquals(intact, RussianOcr.repair(intact))
        assertEquals("Вcтpeча в 1О:30", OcrLayout.clean("Вcтpeча в 1О:30"))
    }

    @Test fun digitsAreContextualAndRangeChecked() {
        assertEquals("20.12.2026 в 10:30", RussianOcr.repair("2О.12.2О26 в 1О:З0"))
        assertEquals("09:05", RussianOcr.repair("О9:О5"))
        val bad = "З1.02.2026 2З:6O 2O2O 3O.5O Каб. А34"
        assertEquals(bad, RussianOcr.repair(bad))
    }

    @Test fun handwrittenYearsAndNumbersSurviveRereading() {
        assertEquals("29 декабря 2026", HandwritingText.normalizeLine("29 декабря 2026"))
        assertEquals("29.12 2026", HandwritingText.normalizeLine("29.12 2026"))
        assertEquals("29 декабря в 20:26", HandwritingText.normalizeLine("29 декабря в 2026"))
        assertTrue(RussianOcr.losesNumbers("Сбор в 14:30, зал 201", "Сбор в 14:30"))
        assertFalse(RussianOcr.losesNumbers("Сбор в 14:30", "Сбор в 14:30, зал 105"))
    }
}
