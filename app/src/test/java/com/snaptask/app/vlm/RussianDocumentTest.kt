package com.snaptask.app.vlm

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class RussianDocumentTest {
    private val context = ExtractionContext(EventParser.DEFAULT_CATEGORIES, LocalDate.of(2026, 12, 20))
    private fun extract(source: String) = EventPlan.from(source, context).complete().single()

    @Test fun ocrCanJoinTheHourToItsUnit() {
        assertEquals(LocalTime.of(9, 0), extract("Собираться къ 9ч. утра.").time)
        assertEquals(LocalTime.of(19, 0), extract("Начало в 7ч.вечера").time)
        assertEquals("19ч. утра", PrintedSchedule.normalize("19ч. утра"))
    }

    @Test fun headingsDoNotDisplaceTheSubject() {
        val event = extract("ОБЪЯВЛЕНИЕ\nСобрание жильцов\n25 декабря 2026 в 18:45\nМесто: актовый зал")
        assertEquals("Собрание жильцов", event.title)
        assertTrue(event.description.contains("актовый зал", ignoreCase = true))
        assertEquals("Лекция по математике", extract("Расписание занятий\nЛекция по математике\n15.02.2027 в 09:05\nАудитория 214").title)
    }

    @Test fun ticketUsesVenueInsteadOfSponsorsAndLegalAddress() {
        val event = extract("Спонсоры\nСК «Салют», ул. Садовая, 12\nМатч команд\nЮр. адрес ул. Ленина, 40\n11 июня | 19.00\nРяд 1 Место 19")
        assertEquals("Матч команд", event.title)
        assertTrue(event.description.contains("Салют"))
        assertTrue(event.description.contains("19"))
        assertFalse(event.description.contains("Ленина"))
    }

    @Test fun receiptsAndOpeningHoursDoNotSetAppointments() {
        for (text in listOf(
            "29.10.2019 | 09:55:30\nОПЛАТА ПРОЕЗДА\nБИЛЕТ\nСУММА 20.00 руб.",
            "Режим работы\n10.00-20.00\nпонедельник - выходной",
            "серия АК-299\n26 руб.\nАВТОБУС\n2020г10.5",
        )) {
            val event = extract(text)
            assertNull(event.time)
            assertNull(event.date)
        }
        assertEquals(LocalTime.of(12, 35), extract("Автобус\nСерия АК\n26 руб.\nВыезд 12:35").time)
        assertTrue(PrintedSchedule.normalize("Режим работы 10:00–20:00\nвыходной\nЗапись 15:50").contains("15:50"))
        assertTrue(PrintedSchedule.normalize("Режим работы 10:00–20:00\nвыходной\nСбор 15:50").contains("Сбор"))
        assertTrue(PrintedSchedule.normalize("Автобус\nСерия АК\n26 руб.\n22 января").contains("22 января"))
    }
}
