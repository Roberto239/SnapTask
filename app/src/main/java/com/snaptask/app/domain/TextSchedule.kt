package com.snaptask.app.domain

import com.snaptask.app.vlm.EventParser
import com.snaptask.app.vlm.SpokenTextNormalizer
import com.snaptask.app.vlm.VoiceEditParser
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

data class ScheduleHint(
    val date: LocalDate?,
    val time: LocalTime?,
    val offsetMinutes: Int?,
    val remainingTitle: String,
)

/** Deliberately conservative. Suggestions never schedule anything until the user accepts. */
object TextSchedule {
    private val datePhrase = Regex(
        """(?iu)(?<![\p{L}\d])(?:(?:в|на|к)\s+)?(?:сегодня|завтра|послезавтра|""" +
            """через\s+(?:\d{1,3}\s+)?(?:день|дня|дней|недел[юиь]|месяц(?:а|ев)?)|""" +
            """(?:следующ[а-яё]+\s+)?(?:понедельник|вторник|сред[ау]|четверг|пятниц[ау]|суббот[ау]|воскресенье)|""" +
            """\d{1,2}-(?:го|е)|\d{4}-\d{2}-\d{2}|\d{1,2}[./]\d{1,2}(?:[./]\d{2,4})?|""" +
            """\d{1,2}\s+(?:января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря)(?:\s+\d{4})?)(?![\p{L}\d])""",
    )
    private val clock = Regex("""(?iu)(?<![\p{L}\d])(?:(?:в|к|на)\s+\d{1,2}(?::\d{2})?|\d{1,2}:\d{2})(?![\p{L}\d:])""")
    private val dayPart = Regex("""(?iu)(?<!\p{L})(утром|дн[её]м|вечером)(?!\p{L})""")
    private val offset = Regex(
        """(?iu)(?<!\p{L})(?:напомни(?:ть)?\s+)?за\s+(?:\d{1,3}\s+)?(?:полчаса|минут[ыуа]?|час(?:а|ов)?|день|дня|дней|недел[юиь])\s+до(?!\p{L})""",
    )
    private val ordinal = Regex("""(\d{1,2})-(?:го|е)$""")
    private val uncertain = Regex("""(?iu)(?<!\p{L})(?:или|либо|примерно|около|возможно|наверное)(?!\p{L})""")

    fun suggest(text: String, today: LocalDate = LocalDate.now()): ScheduleHint? {
        if (text.isBlank() || text.length > 500 || uncertain.containsMatchIn(text)) return null
        val source = SpokenTextNormalizer.normalize(text).trim()
        val offsets = offset.findAll(source).toList()
        if (offsets.size > 1) return null
        val minutes = offsets.singleOrNull()?.let {
            VoiceEditParser.parse("напомни ${it.value}", today)?.addOffsetMinutes ?: return null
        }
        val rest = offset.replace(source, " ")
        val dates = datePhrase.findAll(rest).toList()
        if (dates.size > 1) return null
        val date = dates.singleOrNull()?.let { match ->
            val phrase = match.value.lowercase()
            val day = ordinal.find(phrase)?.groupValues?.get(1)?.toInt()
            if (day != null) {
                if (day !in 1..31) return null
                (0L..2L).map { YearMonth.from(today).plusMonths(it) }
                    .firstOrNull { it.isValidDay(day) && it.atDay(day) >= today }?.atDay(day) ?: return null
            } else {
                if (phrase.contains("через 0 ")) return null
                EventParser.extractDateValue(phrase, today) ?: return null
            }
        }
        val withoutDate = datePhrase.replace(rest, " ")
        val times = clock.findAll(withoutDate).toList()
        val parts = dayPart.findAll(withoutDate).toList()
        if (times.size + parts.size > 1) return null
        val time = if (times.isNotEmpty()) {
            val raw = times.single().value.substringAfterLast(' ').split(':')
            val h = raw.first().toInt()
            val m = raw.getOrNull(1)?.toInt() ?: 0
            if (h !in 0..23 || m !in 0..59) return null
            LocalTime.of(h, m)
        } else when (parts.singleOrNull()?.value?.lowercase()) {
            "утром" -> LocalTime.of(9, 0)
            "днём", "днем" -> LocalTime.of(13, 0)
            "вечером" -> LocalTime.of(19, 0)
            else -> null
        }
        if (date == null && time == null && minutes == null) return null
        val title = dayPart.replace(clock.replace(withoutDate, " "), " ")
            .replace(Regex("""\s+"""), " ").trim(' ', ',', '—', '-', ':')
        return ScheduleHint(date, time, minutes, title)
    }

    fun recommendedOffset(title: String, priority: TaskPriority): Int? {
        val t = title.lowercase().replace('ё', 'е')
        return when {
            listOf("день рождения", "годовщин").any(t::contains) -> 7 * 1440
            listOf("дедлайн", "экзамен", "зачет", "защита", "сдать").any(t::contains) -> 1440
            listOf("врач", "прием", "стоматолог", "вылет", "поезд").any(t::contains) -> 60
            listOf("пара", "семинар", "лекция", "встреча").any(t::contains) || priority == TaskPriority.URGENT -> 15
            else -> null
        }
    }
}
