package com.snaptask.app.study

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.vlm.EventExtraction
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.time.Month

/** A parsed timetable entry. The review sheet is always shown before anything is written. */
data class ImportedClass(
    val event: EventExtraction,
    val until: LocalDate?,
)

/**
 * Conservative offline parser for messages and screenshot OCR containing a timetable.
 * Unclear lines are skipped rather than turned into invented reminders.
 */
object StudySchedule {
    const val MAX_ENTRIES = 60

    private val DAYS = listOf(
        DayToken(Regex("(?iu)(?<![а-яё])(?:понедельник[а-яё]*|пн\\.?)(?![а-яё])"), DayOfWeek.MONDAY),
        DayToken(Regex("(?iu)(?<![а-яё])(?:вторник[а-яё]*|вт\\.?)(?![а-яё])"), DayOfWeek.TUESDAY),
        DayToken(Regex("(?iu)(?<![а-яё])(?:сред[ауы]|ср\\.?)(?![а-яё])"), DayOfWeek.WEDNESDAY),
        DayToken(Regex("(?iu)(?<![а-яё])(?:четверг[а-яё]*|чт\\.?)(?![а-яё])"), DayOfWeek.THURSDAY),
        DayToken(Regex("(?iu)(?<![а-яё])(?:пятниц[а-яё]*|пт\\.?)(?![а-яё])"), DayOfWeek.FRIDAY),
        DayToken(Regex("(?iu)(?<![а-яё])(?:суббот[а-яё]*|сб\\.?)(?![а-яё])"), DayOfWeek.SATURDAY),
        DayToken(Regex("(?iu)(?<![а-яё])(?:воскресень[а-яё]*|вс\\.?)(?![а-яё])"), DayOfWeek.SUNDAY),
    )
    private data class DayToken(val regex: Regex, val day: DayOfWeek)

    private val RANGE = Regex(
        "(?<!\\d)(\\d{1,2})\\s*[:.]\\s*(\\d{2})\\s*[-–—−]\\s*(\\d{1,2})\\s*[:.]\\s*(\\d{2})(?!\\d)",
    )
    private val SINGLE_TIME = Regex("(?<![\\d:.])(\\d{1,2})\\s*[:.]\\s*(\\d{2})(?![\\d:.])")
    private val NUMERIC_DATE = Regex("(?<!\\d)(\\d{1,2})[./](\\d{1,2})(?:[./](\\d{2}|\\d{4}))?(?!\\d)")
    private val TEXT_DATE = Regex(
        "(?iu)(?<!\\p{L})(\\d{1,2})\\s+(январ[яе]|феврал[яе]|март[ае]?|апрел[яе]|ма[йяе]|июн[яе]|июл[яе]|" +
            "август[ае]?|сентябр[яе]|октябр[яе]|ноябр[яе]|декабр[яе])(?:\\s+(\\d{4}))?(?!\\p{L})",
    )
    private val UNTIL = Regex("(?iu)(?<!\\p{L})до\\s+([^|;,\\n]{4,24})")
    private val NUMBER_PREFIX = Regex("^\\s*(?:\\d{1,2}\\s*[.)]|[-–—•*])\\s*")
    /** Room/teacher markers split a title only when they look like details (a number or a name follows). */
    private val DETAIL_START = Regex(
        "(?iu)(?<![а-яё])(?:" +
            "(?:ауд|аудитори[а-яё]*|каб|кабинет[а-яё]*|лаб|лаборатор[а-яё]*|лекц|лекционн[а-яё]*|" +
            "сем|семинар[а-яё]*|практик[а-яё]*)\\.?\\s*\\d" +
            "|(?:преподавател[а-яё]*|препод[а-яё]*|преп|доцент[а-яё]*|доц|профессор[а-яё]*|проф)\\.?\\s+[А-ЯЁA-Z]" +
            "|группа\\s*\\S+" +
            ")(?![а-яё])",
    )
    private val SPACES = Regex("\\s+")
    private val NOISE = Regex(
        "(?iu)^(?:расписание(?:\\s+занятий)?|звонки|перемена|обед|пара|время|день|предмет|аудитория|преподаватель|" +
            "понедельник|вторник|среда|четверг|пятница|суббота|воскресенье|пн|вт|ср|чт|пт|сб|вс)[:\\s]*$",
    )

    fun fromText(text: String, today: LocalDate = LocalDate.now()): List<EventExtraction> =
        parse(text, today).map { it.event }

    fun parse(text: String, today: LocalDate = LocalDate.now()): List<ImportedClass> {
        val clean = text.replace('\u00A0', ' ').replace("\r\n", "\n").replace('\r', '\n')
        if (clean.length > 200_000) return emptyList()
        var defaultUntil: LocalDate? = null
        var weekday: DayOfWeek? = null
        val result = ArrayList<ImportedClass>()
        for (rawLine in clean.lineSequence()) {
            val line = rawLine.trim().trim('|', ' ', '\t')
            if (line.isBlank()) continue
            val dayMatch = DAYS.firstNotNullOfOrNull { token -> token.regex.find(line)?.let { token to it } }
            if (dayMatch != null) weekday = dayMatch.first.day
            if (NOISE.matches(line)) continue
            // A heading such as "Понедельник, 25 декабря" changes the current column/weekday.
            val lineRange = RANGE.find(line)
            val lineTime = lineRange != null || SINGLE_TIME.containsMatchIn(line)
            if (!lineTime) {
                // A header line like "с 01.09.2026 до 30.12.2026" sets the end date for later entries.
                parseUntil(line, today)?.let { defaultUntil = it }
            }
            if (dayMatch != null && !lineTime && !NUMERIC_DATE.containsMatchIn(line) && !TEXT_DATE.containsMatchIn(line)) {
                // If a day cell and a class cell arrived on the same pipe-delimited row, keep parsing below
                // only when there is more than the day name in the row.
                val remainder = line.replace(dayMatch.second.value, "").trim(' ', '|', ',', '-', '–', '—', ';')
                if (remainder.isBlank() || NOISE.matches(remainder) || remainder.length < 3) continue
            }
            val parsed = parseLine(line, weekday, defaultUntil, today) ?: continue
            result += parsed
        }
        return result
            .distinctBy { item ->
                Triple(item.event.date, item.event.time, item.event.title.lowercase())
            }
            .sortedWith(compareBy({ it.event.date }, { it.event.time }))
            .take(MAX_ENTRIES)
    }

    /** Converts spreadsheet rows into the same textual timetable the other importers use. */
    fun fromRows(rows: List<List<String>>, today: LocalDate = LocalDate.now()): List<ImportedClass> {
        val text = rows.take(500).joinToString("\n") { row ->
            row.take(16).joinToString(" | ") { it.replace('\n', ' ').trim() }
        }
        return parse(text, today)
    }

    private fun parseLine(
        line: String,
        weekday: DayOfWeek?,
        defaultUntil: LocalDate?,
        today: LocalDate,
    ): ImportedClass? {
        if (line.length > 400) return null
        val range = RANGE.find(line)
        val single = if (range == null) SINGLE_TIME.find(line) else null
        val start: LocalTime
        val end: LocalTime?
        val timeRange: IntRange?
        when {
            range != null -> {
                val h1 = range.groupValues[1].toIntOrNull() ?: return null
                val m1 = range.groupValues[2].toIntOrNull() ?: return null
                val h2 = range.groupValues[3].toIntOrNull() ?: return null
                val m2 = range.groupValues[4].toIntOrNull() ?: return null
                if (h1 !in 0..23 || h2 !in 0..23 || m1 !in 0..59 || m2 !in 0..59) return null
                start = LocalTime.of(h1, m1)
                end = LocalTime.of(h2, m2)
                if (end == start) return null
                timeRange = range.range
            }
            single != null -> {
                val h = single.groupValues[1].toIntOrNull() ?: return null
                val m = single.groupValues[2].toIntOrNull() ?: return null
                if (h !in 0..23 || m !in 0..59) return null
                start = LocalTime.of(h, m)
                end = null
                timeRange = single.range
            }
            else -> return null
        }

        val span = timeRange ?: return null
        // "до 25.12.2026" describes the end of a series, not the date of this class.
        val untilMatch = UNTIL.find(line)
        val withoutUntil = if (untilMatch != null) line.removeRange(untilMatch.range) else line
        val explicitDate = extractDate(withoutUntil, today)
        // A malformed or impossible date (29.02.2027) must not silently fall back to the previous weekday.
        if (explicitDate == null &&
            (NUMERIC_DATE.containsMatchIn(withoutUntil) || TEXT_DATE.containsMatchIn(withoutUntil))
        ) return null
        val lineUntil = parseUntil(line, today) ?: defaultUntil
        val nextDate = (explicitDate ?: weekday?.let { nextWeekday(today, it) }) ?: return null
        val recurring = explicitDate == null && weekday != null
        val safeUntil = lineUntil?.takeIf { recurring && !it.isBefore(nextDate) }

        var work = line
        work = work.replaceRange(span, " ")
        dayToken(work)?.let { token ->
            token.regex.find(work)?.let { match -> work = work.replaceRange(match.range, " | ") }
        }
        NUMERIC_DATE.find(work)?.let { work = work.replaceRange(it.range, " | ") }
        TEXT_DATE.find(work)?.let { work = work.replaceRange(it.range, " | ") }
        UNTIL.find(work)?.let { work = work.replaceRange(it.range, " | ") }
        work = NUMBER_PREFIX.replace(work.trim(), "")

        val cells = work.split('|').map { it.trim() }.filter { it.isNotBlank() }
        if (cells.isEmpty()) return null
        var titlePart = cells.first()
        val extras = cells.drop(1).toMutableList()
        // "Математика, ауд. 301, Иванов" — commas separate title and details.
        if (titlePart.contains(',')) {
            val parts = titlePart.split(',').map { it.trim() }.filter { it.isNotBlank() }
            if (parts.size > 1) {
                titlePart = parts.first()
                extras.addAll(0, parts.drop(1))
            }
        }
        // Text lines often put the room/teacher right after the subject without a delimiter.
        val detail = DETAIL_START.find(titlePart)
        if (detail != null && detail.range.first >= 2) {
            extras.add(0, titlePart.substring(detail.range.first).trim())
            titlePart = titlePart.substring(0, detail.range.first).trim()
        }
        var title = titlePart.trim(' ', ',', ';', '-', '–', '—', ':', '.')
            .replace(SPACES, " ")
        if (title.length < 2 || title.any { it.isDigit() } && title.count { it.isLetter() } < 2) return null
        if (title.length > 80) title = title.take(80).trimEnd()
        val descParts = extras.map { it.trim(' ', ',', ';', '-', '–', '—', ':') }
            .filter { it.isNotBlank() && !it.equals(title, ignoreCase = true) && it.length <= 160 }
            .distinct()
        val description = descParts.joinToString(" · ").take(400)
        return ImportedClass(
            event = EventExtraction(
                title = title.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() },
                description = description,
                date = nextDate,
                time = start,
                category = "Учёба",
                priority = TaskPriority.NORMAL,
                recurrence = if (recurring) RecurrenceUnit.WEEKLY else RecurrenceUnit.NONE,
                checklist = emptyList(),
                rawText = line.take(400),
                durationMs = 0L,
                generatedTokens = 0,
                endTime = end,
            ),
            until = safeUntil,
        )
    }

    private fun dayToken(text: String): DayToken? =
        DAYS.firstOrNull { it.regex.containsMatchIn(text) }

    fun nextWeekday(today: LocalDate, day: DayOfWeek): LocalDate =
        today.with(TemporalAdjusters.nextOrSame(day))

    private fun parseUntil(text: String, today: LocalDate): LocalDate? {
        for (match in UNTIL.findAll(text)) {
            extractDate(match.groupValues[1], today)?.let { return it }
        }
        return null
    }

    private fun extractDate(text: String, today: LocalDate): LocalDate? {
        NUMERIC_DATE.find(text)?.let { match ->
            val day = match.groupValues[1].toIntOrNull() ?: return@let
            val month = match.groupValues[2].toIntOrNull() ?: return@let
            val rawYear = match.groupValues[3]
            if (month !in 1..12 || day !in 1..31) return@let
            if (rawYear.isNotBlank()) {
                val year = rawYear.toInt().let { if (it < 100) 2000 + it else it }
                return runCatching { LocalDate.of(year, month, day) }.getOrNull()
            }
            val candidate = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return@let
            return if (candidate.isBefore(today)) {
                runCatching { candidate.plusYears(1) }.getOrNull()
            } else candidate
        }
        TEXT_DATE.find(text)?.let { match ->
            val day = match.groupValues[1].toIntOrNull() ?: return@let
            val month = monthNumber(match.groupValues[2]) ?: return@let
            val year = match.groupValues[3].toIntOrNull()
            if (year != null) return runCatching { LocalDate.of(year, month, day) }.getOrNull()
            val candidate = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return@let
            return if (candidate.isBefore(today)) {
                runCatching { candidate.plusYears(1) }.getOrNull()
            } else candidate
        }
        return null
    }

    private fun monthNumber(raw: String): Int? {
        val value = raw.lowercase().replace('ё', 'е')
        return Month.entries.firstOrNull { month ->
            val stem = when (month) {
                Month.JANUARY -> "январ"
                Month.FEBRUARY -> "феврал"
                Month.MARCH -> "март"
                Month.APRIL -> "апрел"
                Month.MAY -> "ма"
                Month.JUNE -> "июн"
                Month.JULY -> "июл"
                Month.AUGUST -> "август"
                Month.SEPTEMBER -> "сентябр"
                Month.OCTOBER -> "октябр"
                Month.NOVEMBER -> "ноябр"
                Month.DECEMBER -> "декабр"
            }
            if (month == Month.MAY) value == "май" || value == "мая" || value == "мае" else value.startsWith(stem)
        }?.value
    }
}
