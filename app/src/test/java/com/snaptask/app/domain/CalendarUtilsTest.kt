package com.snaptask.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarUtilsTest {

    @Test
    fun `month grid starts on monday and has 42 days`() {
        val month = YearMonth.of(2026, 12)
        val days = CalendarUtils.monthGrid(month)

        assertEquals(42, days.size)
        assertEquals(DayOfWeek.MONDAY, days.first().dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, days.last().dayOfWeek)
        assertTrue(days.contains(LocalDate.of(2026, 12, 1)))
        assertTrue(days.contains(LocalDate.of(2026, 12, 31)))
    }

    @Test
    fun `month grid covers previous and next month edges`() {
        val month = YearMonth.of(2026, 12)
        val days = CalendarUtils.monthGrid(month)

        assertEquals(LocalDate.of(2026, 11, 30), days.first())
        assertEquals(LocalDate.of(2027, 1, 10), days.last())
    }

    @Test
    fun `week days run from monday to sunday`() {
        val days = CalendarUtils.weekDays(LocalDate.of(2026, 12, 13))

        assertEquals(7, days.size)
        assertEquals(LocalDate.of(2026, 12, 7), days.first())
        assertEquals(LocalDate.of(2026, 12, 13), days.last())
        assertEquals(DayOfWeek.SUNDAY, days.last().dayOfWeek)
    }
}
