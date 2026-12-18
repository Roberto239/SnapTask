package com.snaptask.app.ui.util

import com.snaptask.app.domain.DateUtils
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RU: Locale = Locale.forLanguageTag("ru")

private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", RU)
private val DATE_SHORT_FORMAT = DateTimeFormatter.ofPattern("d MMM", RU)
private val DATE_FULL_FORMAT = DateTimeFormatter.ofPattern("d MMMM, EEEE", RU)
private val DATE_WITH_YEAR_FORMAT = DateTimeFormatter.ofPattern("d MMMM yyyy", RU)
private val MONTH_FORMAT = DateTimeFormatter.ofPattern("LLLL yyyy", RU)
private val WEEKDAY_SHORT_FORMAT = DateTimeFormatter.ofPattern("EE", RU)

private fun String.capitalized(): String =
    replaceFirstChar { if (it.isLowerCase()) it.titlecase(RU) else it.toString() }

fun formatTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(DateUtils.zone).format(TIME_FORMAT)

fun formatDate(epochMillis: Long): String =
    DateUtils.toLocalDate(epochMillis).format(DATE_SHORT_FORMAT)

fun formatDateTime(epochMillis: Long): String =
    "${formatDate(epochMillis)}, ${formatTime(epochMillis)}"

fun formatDayHeader(date: LocalDate): String = date.format(DATE_FULL_FORMAT).capitalized()

fun formatDateWithYear(date: LocalDate): String = date.format(DATE_WITH_YEAR_FORMAT)

fun formatMonth(month: YearMonth): String = month.atDay(1).format(MONTH_FORMAT).capitalized()

fun formatWeekdayShort(date: LocalDate): String = date.format(WEEKDAY_SHORT_FORMAT).capitalized()

fun formatWeekRange(date: LocalDate): String {
    val start = date.with(DayOfWeek.MONDAY)
    val end = start.plusDays(6)
    val sameMonth = start.month == end.month
    return if (sameMonth) {
        "${start.dayOfMonth}–${end.dayOfMonth} ${end.format(DateTimeFormatter.ofPattern("MMMM yyyy", RU))}"
    } else {
        "${start.format(DATE_SHORT_FORMAT)} – ${end.format(DATE_WITH_YEAR_FORMAT)}"
    }
}
