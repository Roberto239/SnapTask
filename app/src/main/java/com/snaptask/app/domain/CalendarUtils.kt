package com.snaptask.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

object CalendarUtils {

    /** Всегда 6 недель (42 дня), неделя начинается с понедельника. */
    fun monthGrid(month: YearMonth): List<LocalDate> {
        val first = month.atDay(1)
        val start = first.minusDays((first.dayOfWeek.value - 1).toLong())
        return (0 until 42).map { start.plusDays(it.toLong()) }
    }

    fun weekDays(date: LocalDate): List<LocalDate> {
        val monday = date.with(DayOfWeek.MONDAY)
        return (0 until 7).map { monday.plusDays(it.toLong()) }
    }
}
