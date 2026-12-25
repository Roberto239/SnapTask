package com.snaptask.app.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLayoutTest {
    private fun box(text: String, x: Int, y: Int, w: Int, confidence: Float = .98f) =
        OcrLine(text, confidence, TextBox(x, y, x + w, y + 24))

    @Test
    fun `wrapped dates and teachers stay in their columns despite empty cells and shuffled boxes`() {
        val lines = listOf(
            box("22:22", 55, 60, 65), box("*lз55", 600, 60, 75),
            box("Защита лаб 19.12.2026", 150, 200, 320),
            box("Предстоящие промежутки времени", 55, 300, 490),
            box("Дата", 100, 420, 60), box("Учитель", 240, 418, 105),
            box("Место", 500, 416, 75), box("Прип", 610, 415, 50),
            box("суббота", 100, 500, 115), box("Иванов", 239, 501, 85),
            box("19", 100, 535, 26), box("Иван", 238, 536, 70),
            box("декабря", 101, 570, 110), box("Иванович", 240, 571, 121),
            box("2026", 102, 605, 67), box("15:55 –", 102, 640, 90), box("16:02", 103, 675, 65),
            box("суббота", 100, 745, 115), box("Иванов", 240, 745, 85), box("101", 500, 745, 45),
            box("19", 101, 780, 26), box("Иван", 239, 780, 70),
            box("декабря", 100, 815, 110), box("Иванович", 240, 815, 121),
            box("2026", 103, 850, 67), box("16:02 –", 102, 885, 90), box("16:09", 103, 920, 65),
            box("Вы не можете записаться на другие новые", 55, 1000, 620),
            box("встречи в этом элементе курса.", 55, 1035, 550),
            box("courses.example.ru", 200, 1400, 200), box("п", 50, 1500, 18), box("125", 550, 1500, 48),
        )
        val expected = """
            Защита лаб 19.12.2026
            Дата | Учитель | Место
            суббота 19 декабря 2026 15:55–16:02 | Иванов Иван Иванович
            суббота 19 декабря 2026 16:02–16:09 | Иванов Иван Иванович | 101
        """.trimIndent()
        val actual = OcrLayout.document(lines.reversed(), imageHeight = 1600)
        assertEquals(expected, actual)
        assertEquals(expected, OcrLayout.clean(actual))
        assertEquals(TextBox(55, 60, 120, 84), lines.first().box)
    }

    @Test
    fun `retains empty middle columns and separates adjacent rows`() {
        val document = OcrLayout.document(
            listOf(
                box("Время", 20, 100, 85), box("Предмет", 200, 100, 115), box("Кабинет", 400, 100, 100),
                box("10:00", 20, 170, 75), box("105", 400, 175, 60),
                box("11:00", 20, 205, 75), box("Физика", 200, 205, 115), box("308", 400, 205, 60),
            ),
        )
        assertEquals("Время | Предмет | Кабинет\n10:00 | | 105\n11:00 | Физика | 308", document)
    }

    @Test
    fun `cleans browser controls without treating time of an ordinary note as status`() {
        val note = "22:22\nПозвонить другу"
        assertEquals(note, OcrLayout.clean(note))
        val noisy = "10:30 4G 90%\n22:22\n*lз55\nп 125\nМеню\nГлавная Профиль\nНазад\n" +
            "Концерт https://example.org/b?q=9\n19.12.2026 20 : 00"
        assertEquals("Концерт\n19.12.2026 20:00", OcrLayout.clean(noisy))
        assertEquals("Иванов И.И.\nУчёба", OcrLayout.document(listOf(OcrLine("Иванов И.И.", .98f), OcrLine("Учёба", .9f))))
    }

    @Test
    fun `only uncertain region is retried and icons do not start PARSeq`() {
        assertFalse(OcrQuality.shouldRetry(box("12:30", 50, 300, 100), true, 1100))
        assertTrue(OcrQuality.shouldRetry(box("чект", 50, 300, 100, .61f), true, 1100))
        assertFalse(OcrQuality.shouldRetry(box("ик", 50, 20, 100, .61f), true, 1100))
        assertFalse(OcrQuality.shouldRetry(box("п 125", 50, 300, 100, .61f), false, 1100))
    }
}
