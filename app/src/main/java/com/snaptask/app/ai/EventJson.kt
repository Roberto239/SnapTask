package com.snaptask.app.ai

import com.snaptask.app.domain.TaskTitleValidator
import com.snaptask.app.vlm.EventExtraction
import com.snaptask.app.vlm.EventHeuristics
import com.snaptask.app.vlm.EventParser
import java.time.LocalDate
import java.time.LocalTime

internal fun sortedEvents(events: List<EventExtraction>): List<EventExtraction> = events
    .distinctBy { Triple(it.date, it.time, TaskTitleValidator.normalize(it.title).lowercase().replace('ё', 'е')) }
    .sortedWith(compareBy({ it.date ?: LocalDate.MAX }, { it.time ?: LocalTime.MAX }))
    .take(10)

/** Match complete OCR tokens, including the year and both ends of a range. Do not interpret
 * components of a date as a time, or use the prompt's reference date as evidence. */
internal class TemporalEvidence(private val source: String, private val today: LocalDate) {
    private val dates = mutableSetOf<LocalDate>()
    private val times = mutableSetOf<LocalTime>()

    init {
        for (match in markers.findAll(source)) {
            val token = match.value
            val date = EventParser.extractDateValue(token, today)
            if (date != null) dates.add(date) else EventParser.extractTimeValue(token)?.let(times::add)
        }
        source.lineSequence().forEach { line ->
            EventHeuristics.extractWeekdayDate(line, today)?.let(dates::add)
            EventHeuristics.extractThroughDate(line, today)?.let(dates::add)
            EventHeuristics.extractDayOfMonthDate(line, today)?.let(dates::add)
            EventHeuristics.extractBareHour(line)?.let(times::add)
        }
    }

    fun permits(date: LocalDate?, start: LocalTime?, end: LocalTime?): Boolean =
        (date == null || date in dates) && (start == null || start in times) &&
            (end == null || (start != null && end > start && end in times))

    fun permitsText(text: String): Boolean =
        markers.findAll(text).all { match ->
            val raw = match.value
            source.contains(raw, ignoreCase = true) ||
                EventParser.extractDateValue(raw, today)?.let { it in dates } == true ||
                EventParser.extractTimeValue(raw)?.let { it in times } == true
        }

    private companion object {
        val markers = Regex(
            """(?iu)(?<!\d)(?:\d{4}-\d{2}-\d{2}|\d{1,2}[./]\d{1,2}(?:[./]\d{2,4})?|\d{1,2}:\d{2}|""" +
                """\d{1,2}\s+(?:январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-яё]*(?:\s+\d{4})?)(?!\d)""" +
                """|\b(?:сегодня|завтра|послезавтра)\b""",
        )
    }
}
