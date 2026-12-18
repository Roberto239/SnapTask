package com.snaptask.app.vlm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTextCompactorTest {

    @Test
    fun `keeps key event lines and drops interface noise`() {
        val ocr = """
            dc.zdrav74.ru/inst
            ОбычНЫй Записать пациента
            Услуга
            Запись завершена
            Услуга: Прием (осмотр, консультация) врача-стоматолога повторный
            Отделение/Кабинет: Стоматологическое отделение (пр. Ленина 82/123 (пр. Ленина, 82) Кабинет
            первичного приема
            Врач: Маслянко М.А.
            Дата назначения: 14.12.2026 09:20 Понедельник
            Талон на прием Информированного согласия ИС на операцию
        """.trimIndent()

        val compact = OcrTextCompactor.compact(ocr)
        val lines = compact.lines()

        assertTrue(lines.any { it.startsWith("Услуга:") })
        assertTrue(lines.any { it.startsWith("Отделение/Кабинет") })
        assertTrue(lines.any { it.startsWith("Врач:") })
        assertTrue(lines.any { it.startsWith("Дата назначения") })
        assertFalse(lines.any { it.contains("Талон на прием") })
        assertFalse(lines.any { it == "Запись завершена" })
        assertFalse(lines.any { it == "Услуга" })
        assertTrue(compact.length <= 1200)
    }

    @Test
    fun `keeps general event lines with date and time`() {
        val ocr = """
            Встреча с Ивановым
            Завтра в 15:30
            Кафе Пушкин, ул. Ленина 10
            Принести документы
        """.trimIndent()

        val compact = OcrTextCompactor.compact(ocr)

        assertTrue(compact.contains("Встреча с Ивановым"))
        assertTrue(compact.contains("Завтра в 15:30"))
        assertTrue(compact.contains("Кафе Пушкин"))
    }

    @Test
    fun `keeps short concert note with title before date`() {
        val ocr = """
            Концерт
            29 декабря 15:00
            С собой паспорт
        """.trimIndent()

        val compact = OcrTextCompactor.compact(ocr)

        assertEquals("Концерт\n29 декабря 15:00\nС собой паспорт", compact)
    }

    @Test
    fun `keeps short cabinet note with place and checklist`() {
        val ocr = """
            6 января 11:30
            301 кабинет
            Взять чек-лист
        """.trimIndent()

        val compact = OcrTextCompactor.compact(ocr)

        assertEquals("6 января 11:30\n301 кабинет\nВзять чек-лист", compact)
    }

    @Test
    fun `falls back to first non-noise lines when nothing matches`() {
        val ocr = """
            Талон на прием
            Позвонить врачу
            Купить хлеб
        """.trimIndent()

        val compact = OcrTextCompactor.compact(ocr)

        assertEquals("Позвонить врачу\nКупить хлеб", compact)
    }
}
