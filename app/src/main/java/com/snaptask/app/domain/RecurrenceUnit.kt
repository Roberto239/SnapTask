package com.snaptask.app.domain

import java.time.DayOfWeek
import java.time.LocalDate

enum class RecurrenceUnit(val value: Int, val label: String) {
    NONE(0, "Нет"),
    DAILY(1, "Ежедневно"),
    WEEKLY(2, "Еженедельно"),
    MONTHLY(3, "Ежемесячно"),
    WEEKDAYS(4, "По будням"),
    BIWEEKLY(5, "Каждые 2 недели"),
    YEARLY(6, "Ежегодно"),
    ;

    companion object {
        fun fromValue(value: Int): RecurrenceUnit = entries.firstOrNull { it.value == value } ?: NONE
    }
}

/** Человекочитаемое описание повторения с учётом выбранной даты-якоря. */
fun RecurrenceUnit.summary(dueDate: LocalDate?): String? = when (this) {
    RecurrenceUnit.NONE -> null
    RecurrenceUnit.DAILY -> "Каждый день"
    RecurrenceUnit.WEEKLY -> dueDate?.let {
        "Каждую неделю, по ${weekdayDative(it.dayOfWeek)}"
    } ?: "Каждую неделю"
    RecurrenceUnit.MONTHLY -> dueDate?.let { "Каждого ${it.dayOfMonth} числа" } ?: "Каждый месяц"
    RecurrenceUnit.WEEKDAYS -> "По будням, пн–пт"
    RecurrenceUnit.BIWEEKLY -> dueDate?.let {
        "Каждые 2 недели, по ${weekdayDative(it.dayOfWeek)}"
    } ?: "Каждые 2 недели"
    RecurrenceUnit.YEARLY -> dueDate?.let {
        "Каждый год, ${it.dayOfMonth} ${monthGenitive(it.monthValue)}"
    } ?: "Каждый год"
}

private fun weekdayDative(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "понедельникам"
    DayOfWeek.TUESDAY -> "вторникам"
    DayOfWeek.WEDNESDAY -> "средам"
    DayOfWeek.THURSDAY -> "четвергам"
    DayOfWeek.FRIDAY -> "пятницам"
    DayOfWeek.SATURDAY -> "субботам"
    DayOfWeek.SUNDAY -> "воскресеньям"
}

private fun monthGenitive(month: Int): String = when (month) {
    1 -> "января"
    2 -> "февраля"
    3 -> "марта"
    4 -> "апреля"
    5 -> "мая"
    6 -> "июня"
    7 -> "июля"
    8 -> "августа"
    9 -> "сентября"
    10 -> "октября"
    11 -> "ноября"
    else -> "декабря"
}
