package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEventTest {
    private val context = ExtractionContext(EventParser.DEFAULT_CATEGORIES, LocalDate.of(2026, 12, 15))

    @Test fun ticketDatesAndMixedScriptMeridiemAreNormalized() {
        val ticket = EventParser.parseEvents("Концерт\nWED NOV 17 2021 8:00 РM", context).single()
        assertEquals(LocalDate.of(2021, 11, 17), ticket.date)
        assertEquals(LocalTime.of(20, 0), ticket.time)
        assertEquals("0:05", PrintedSchedule.normalize("12:05 AM"))
        assertEquals("12:05", PrintedSchedule.normalize("12:05p.m."))
        assertEquals("2028-02-29", PrintedSchedule.normalize("February 29, 2028"))
        assertEquals("Feb 29 2027", PrintedSchedule.normalize("Feb 29 2027"))
        assertEquals("2027-09-10", PrintedSchedule.normalize("Sept. 10, 2027"))
        assertEquals("19:45", PrintedSchedule.normalize("19:45"))
    }

    @Test fun ticketPriceBeforeAnExplicitTimeIsNotTheStartTime() {
        val source = "Балкон\n$15.15 $15.15\nКонцерт\nWED NOV 17 2021 8:00 РM"
        val event = EventParser.parseEvents(source, context).single()
        assertEquals(LocalDate.of(2021, 11, 17), event.date)
        assertEquals(LocalTime.of(20, 0), event.time)
        val appointment = EventParser.parseEvents("Встреча 14.12.2026 09.20", context).single()
        assertEquals(LocalTime.of(9, 20), appointment.time)
    }

    @Test fun russianPrintedNoticeWithDayPart() {
        val event = EventParser.parseEvents("Субботник\n21 сего апрѣля. Собираться к 9 ч. утра.", context).single()
        assertEquals(LocalDate.of(2027, 4, 21), event.date)
        assertEquals(LocalTime.of(9, 0), event.time)
        assertEquals("19:00", PrintedSchedule.normalize("7 часов вечера"))
    }

    @Test fun receiptTimesAreNotAppointmentsButExplicitPickupStillIs() {
        val receipt = "Cashier: FastLane3\n13:37:34\n10/23/10\nCASH\nCHANGE 1.01\nTerm:23 | Store:738 | 13:38:09"
        val event = EventParser.parseEvents(receipt, context).single()
        assertNull(event.time)
        assertNull(event.date)
        val pickup = EventParser.parseEvents("$receipt\nЗабрать заказ 18.12.2026 в 16:30", context).single()
        assertEquals(LocalDate.of(2026, 12, 18), pickup.date)
        assertEquals(LocalTime.of(16, 30), pickup.time)
        val note = "Завтра в 10:00 кассир принимает оплату наличными"
        assertEquals(note, PrintedSchedule.normalize(note))
    }

    @Test fun oneAppointmentKeepsChecklistAndActionsAlongsideInterval() {
        val source = "Собеседование 20.12.2026 10:00–11:00\nКабинет 203"
        val withItems = EventParser.parseEvents("$source\n☐Паспорт\n□ Анкета", context).single()
        assertEquals(listOf("Паспорт", "Анкета"), withItems.checklist)
        val withAction = EventParser.parseEvents("$source\nВзять паспорт", context).single()
        assertTrue(withAction.description.contains("10:00–11:00"))
        assertTrue(withAction.description.contains("Взять паспорт"))
    }

    @Test fun modelCannotBorrowADetailFromAnotherAppointment() {
        val source = "Лекция 19.12.2026 14:00\nПрактика 20.12.2026 16:00 Принести микроскоп"
        val events = EventParser.parseEvents(source, context, "1|Лекция|Принести микроскоп")
        assertEquals(2, events.size)
        assertFalse(events.first().description.contains("микроскоп"))
    }

    @Test
    fun `clean table and interleaved old OCR yield two consecutive appointments`() {
        val clean = """
            Защита лаб 19.12.2026
            Дата | Учитель | Место
            суббота 19 декабря 2026 15:55–16:02 | Иванов Иван Иванович
            суббота 19 декабря 2026 16:02–16:09 | Иванов Иван Иванович
        """.trimIndent()
        val noisy = """
            10:30 4G 90%
            22:22
            *lз55
            Защита лаб 19.12.2026
            Предстоящие промежутки времени
            Дата Учитель Место Прип
            суббота Иванов
            19 Иван
            декабря Иванович
            2026
            15:55 –
            16:02
            суббота Иванов
            19 Иван
            декабря Иванович
            2026
            16:02 –
            16:09
            Вы не можете записаться на другие новые
            встречи в этом элементе курса.
            site.example.ru
            п 125
        """.trimIndent()
        for (text in listOf(noisy, clean)) {
            val plan = EventPlan.from(text, context)
            assertFalse(plan.needsModel)
            val events = plan.complete()
            assertEquals(2, events.size)
            assertEquals(listOf("15:55", "16:02"), events.map { it.time.toString() })
            assertEquals(listOf("16:02", "16:09"), events.map { it.endTime.toString() })
            events.forEach {
                assertEquals("Защита лабораторной работы", it.title)
                assertEquals(LocalDate.of(2026, 12, 19), it.date)
                assertEquals("Преподаватель: Иванов Иван Иванович. ${it.time}–${it.endTime}.", it.description)
                assertEquals("Учёба", it.category)
                assertTrue(it.checklist.isEmpty())
                assertFalse(EventValidation.isDump(it.description, text))
            }
        }
    }

    @Test
    fun `column mapping prevents leaking another teacher or room between days`() {
        val text = """
            Дата | Начало | Окончание | Предмет | Преподаватель | Аудитория
            21.12.2026 | 9:00 | 9:45 | Физика | ПЕТРОВА АННА | 203
            20.12.2026 | 9:00 | 9:40 | История | Иванов Иван | 301
            20.12.2026 | 9:00 | 9:40 | История | Иванов Иван | 301
        """.trimIndent()
        val events = EventParser.parseEvents(text, context, "1|Экзамен|Аудитория 999\n2|Ошибка|Иванов")
        assertEquals(listOf("История", "Физика"), events.map { it.title })
        assertEquals(
            listOf(
                "Преподаватель: Иванов Иван. Аудитория 301, 09:00–09:40.",
                "Преподаватель: Петрова Анна. Аудитория 203, 09:00–09:45.",
            ),
            events.map { it.description },
        )
    }

    @Test
    fun `plain schedule uses heading date and caps sorted distinct start times`() {
        val text = "Собеседования 23.12.2026\n" +
            (18 downTo 7).joinToString("\n") { "$it:00–$it:35" } + "\n7:00–7:35"
        val events = EventParser.parseEvents(text, context)
        assertEquals(10, events.size)
        assertEquals((7..16).toList(), events.map { it.time?.hour })
        assertTrue(events.all { it.date == LocalDate.of(2026, 12, 23) && it.title == "Собеседования" })
    }

    @Test
    fun `no model timestamps and no guessed alternatives or negative ranges`() {
        val invented = EventParser.parse("Дата: 01.01.2030\nВремя: 13:15", "Позвонить бабушке", context.today)
        assertNull(invented.date)
        assertNull(invented.time)
        val alternatives = EventParser.parseEvents("Лекция 19.12.2026 в 10:00 или 11:00", context)
        assertNull(alternatives.single().time)
        val interval = EventParser.parseEvents("Экзамен 19.12.2026 10:30–10:20", context)
        assertNull(interval.single().endTime)
        val uncertain = EventParser.parseEvents("Встреча в пятницу утром", context)
        assertNull(uncertain.single().time)
        assertTrue(EventParser.parseEvents("Меню\nПрофиль\nВы не можете записаться\nsite.example.ru", context).isEmpty())
    }

    @Test
    fun `one repeated event instead of cloned weekly appointments`() {
        val source = "Каждый вторник в 19:00 тренировка\nКаждый вторник в 19:00 тренировка"
        val event = EventParser.parseEvents(source, context).single()
        assertEquals(RecurrenceUnit.WEEKLY, event.recurrence)
        assertEquals("Тренировка", event.title)
        assertEquals(LocalTime.of(19, 0), event.time)
    }

    @Test
    fun `validation rejects long copies links labels invented rooms and times`() {
        val text = "Семинар по физике\nВзять учебник\n19.12.2026 10:00\nКабинет 203"
        val original = EventExtraction(
            text, text.replace('\n', ' '), LocalDate.of(2029, 1, 1), LocalTime.NOON,
            checklist = listOf("Открыть https://phish.invalid", "Паспорт"),
            rawText = "", durationMs = 0, generatedTokens = 0, endTime = LocalTime.of(13, 30),
        )
        for (detail in listOf(original.description, "Кабинет 204", "Меню | Предмет", "расписание ".repeat(45))) {
            val clean = EventValidation.sanitize(original.copy(description = detail), text)
            assertEquals("Семинар по физике", clean.title)
            assertEquals("Взять учебник.", clean.description)
            assertNull(clean.date)
            assertNull(clean.time)
            assertNull(clean.endTime)
            assertTrue(clean.checklist.isEmpty())
        }
        val copy = "взять с собой все документы на работу и получить отчёт"
        assertTrue(EventValidation.isDump(copy, "Семинар\n$copy\nАдрес"))
    }
}
