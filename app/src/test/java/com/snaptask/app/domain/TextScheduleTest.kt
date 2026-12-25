package com.snaptask.app.domain

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextScheduleTest {
    private val today = LocalDate.of(2026, 12, 23)

    @Test fun previewRelativeDatesAndKeepTitle() {
        val tomorrow = requireNotNull(TextSchedule.suggest("Позвонить завтра в 15:00", today))
        assertEquals(today.plusDays(1), tomorrow.date)
        assertEquals(LocalTime.of(15, 0), tomorrow.time)
        assertEquals("Позвонить", tomorrow.remainingTitle)
        val friday = requireNotNull(TextSchedule.suggest("В пятницу вечером кино", today))
        assertEquals(today.plusDays(2), friday.date)
        assertEquals(LocalTime.of(19, 0), friday.time)
        assertEquals(today.plusWeeks(2), TextSchedule.suggest("через 2 недели", today)?.date)
    }

    @Test fun ordinalNeverSilentlyClampsToAnotherDay() {
        assertEquals(today.plusDays(2), TextSchedule.suggest("25-го", today)?.date)
        assertEquals(LocalDate.of(2027, 3, 31), TextSchedule.suggest("31-го", LocalDate.of(2027, 2, 1))?.date)
        assertNull(TextSchedule.suggest("32-го", today))
    }

    @Test fun offsetIsRelativeToTheTask() {
        val hint = requireNotNull(TextSchedule.suggest("за 2 часа до", today))
        assertEquals(120, hint.offsetMinutes)
        assertNull(hint.date)
        assertNull(hint.time)
    }

    @Test fun ambiguousOrImpossibleDoesNotChangeFields() {
        listOf("завтра или в пятницу", "сегодня завтра", "в 14:15 и в 15:00",
            "в 29:70", "25.14.2026", "примерно в 17:00", "Купить 4 тетради").forEach {
            assertNull(it, TextSchedule.suggest(it, today))
        }
    }
}
