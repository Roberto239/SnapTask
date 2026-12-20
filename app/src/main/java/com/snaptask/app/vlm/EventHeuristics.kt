package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderSchedule
import com.snaptask.app.domain.TaskPriority
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * Эвристики для полей, которые раньше не извлекались: повторение, приоритет,
 * относительные даты, время без минут и очистка названия от фрагментов «когда».
 * Все методы чистые и не зависят от Android.
 */
internal object EventHeuristics {

    private val WHITESPACE = Regex("\\s+")

    private const val WEEKDAY_WORD =
        "(?:понедельник[а-яё]*|вторник[а-яё]*|сред(?:а|у|ы|е|ой|ам)|четверг[а-яё]*|" +
            "пятниц(?:а|у|ы|е|ей|ам)|суббот(?:а|у|ы|е|ей|ам)|воскресень[а-яё]*)"

    private val WEEKDAY = Regex("(?iu)(?<![а-яё])($WEEKDAY_WORD)(?![а-яё])")
    private val WEEKDAY_EXACT = Regex("(?iu)^\\s*$WEEKDAY_WORD\\s*$")
    private val WEEKDAY_PLURAL =
        "(?:понедельникам|вторникам|средам|четвергам|пятницам|субботам|воскресеньям)"

    private val THROUGH = Regex(
        "(?iu)\\bчерез\\s+(?:(\\d{1,3}|пар[уы]|нескольк[оа])\\s+)?" +
            "(день|дня|дней|недел[юиь]|недели|недель|месяц|месяца|месяцев)\\b",
    )
    private val DAY_OF_MONTH = Regex("(?iu)(?<![\\d.])(\\d{1,2})\\s*(?:-?го|числа|число)(?![а-яё])")
    private val EVERY_DAY_OF_MONTH = Regex("(?iu)каждого\\s+(\\d{1,2})(?:-?го)?(?!\\d)")

    private val BARE_HOUR = Regex(
        "(?iu)(?:^|[\\s(])(?:в|во|к)\\s+(\\d{1,2})(?:\\s*(?:час(?:ов|а)?|ч\\.?))?" +
            "(?![\\d:.\\-]|\\s*(?:кабинет|этаж|групп|курс|класс|раз|дн|недел|месяц|год|руб|процент|" +
            "человек|минут|магазин|штук))",
    )
    private val BARE_HOUR_REPLACE = Regex(
        "(?iu)(?:^|[\\s(])(?:в|во|к)\\s+\\d{1,2}(?:\\s*(?:час(?:ов|а)?|ч\\.?))?" +
            "(?:\\s+(?:утра|дня|вечера|ночи))?" +
            "(?![\\d:.\\-]|\\s*(?:кабинет|этаж|групп|курс|класс|раз|дн|недел|месяц|год|руб|процент|" +
            "человек|минут|магазин|штук))",
    )

    private val ISO_DATE = Regex("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
    private val NUMERIC_DATE = Regex("(?<!\\d)(\\d{1,2})[./](\\d{1,2})(?:[./](\\d{2,4}))?(?!\\d)")
    private val TEXT_DATE = Regex(
        "(?iu)(?<![\\d.])(\\d{1,2})\\s+" +
            "(январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-яё]*" +
            "(?:\\s+(\\d{4})(?:\\s*(?:г\\.?|года))?)?",
    )
    private val PREP_WEEKDAY = Regex(
        "(?iu)(?<![а-яё])(?:в|во|на|по)\\s+(?:(?:следующ|этой|эту)[а-яё]*\\s+)?$WEEKDAY_WORD(?![а-яё])",
    )
    private val RELATIVE_WORD = Regex("(?iu)(?<![а-яё])(?:завтра|послезавтра|сегодня)(?![а-яё])")
    private val RELATIVE_PHRASE = Regex(
        "(?iu)(?<![а-яё])(?:(?:на|в)\\s+)?(?:следующей|этой|следующем|этом)\\s+" +
            "(?:неделе|месяце|году)(?![а-яё])",
    )
    private val THROUGH_FRAGMENT = THROUGH
    private val DAY_OF_MONTH_FRAGMENT = DAY_OF_MONTH
    private val EVERY_DAY_OF_MONTH_FRAGMENT = EVERY_DAY_OF_MONTH

    private val RECURRENCE_FRAGMENT = Regex(
        "(?iu)\\b(?:кажд(?:ый|ую|ое|ые|ого)\\s+" +
            "(?:день|утро|вечер|ночь|неделю|месяц|год|вторую\\s+неделю|(?:2|две)\\s+недели|" +
            "будний\\s+день|$WEEKDAY_WORD|числа|\\d{1,2}(?:-?го)?(?:\\s+числа)?)|" +
            "ежедневно|еженедельно|ежемесячно|ежегодно|" +
            "раз\\s+в\\s+(?:день|неделю|месяц|год|(?:2|две)\\s+недели)|" +
            "по\\s+(?:будням|$WEEKDAY_PLURAL|утрам|вечерам|дням|\\d{1,2}\\s*числам))\\b",
    )
    // «утра/дня/вечера/ночи» после времени — часть «когда», а не названия.
    private val TIME_OF_DAY_AFTER_CLOCK = "(?:\\s+(?:утра|дня|вечера|ночи))?"
    private val TIME_WITH_PREP_FRAGMENT = Regex(
        "(?iu)(?<![а-яё])(?:в|во|к|до|около|после)\\s+\\d{1,2}[:.]\\d{2}(?!\\d)$TIME_OF_DAY_AFTER_CLOCK",
    )
    private val TIME_FRAGMENT = Regex(
        "(?<!\\d)\\d{1,2}[:.]\\d{2}(?!\\d)$TIME_OF_DAY_AFTER_CLOCK",
    )
    private val YEARLY_DAY_MONTH = Regex(
        "(?iu)(?<![\\d.])(\\d{1,2})\\s+" +
            "(январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-яё]*",
    )

    // Повторение.
    private val DAILY_CUE = Regex(
        "(?iu)(?:кажд(?:ый|ое|ую)\\s+(?:день|утро|вечер|ночь)|" +
            "ежедневно|раз\\s+в\\s+день|по\\s+(?:утрам|вечерам|дням))",
    )
    private val WEEKLY_CUE = Regex(
        "(?iu)(?:кажд(?:ую|ый|ое)\\s+(?:неделю|$WEEKDAY_WORD)|еженедельно|раз\\s+в\\s+неделю|" +
            "по\\s+$WEEKDAY_PLURAL|по\\s+выходным)",
    )
    private val MONTHLY_CUE = Regex(
        "(?iu)(?:кажд(?:ый|ое|ого)\\s+(?:месяц|числа|\\d{1,2}(?:-?го)?(?:\\s+числа)?)|" +
            "ежемесячно|раз\\s+в\\s+месяц|\\d{1,2}\\s*(?:-?го|числа)\\s+каждого\\s+месяца|" +
            "по\\s+\\d{1,2}\\s*числам)",
    )
    private val WEEKDAYS_CUE = Regex(
        "(?iu)(?:по\\s+будням|кажд(?:ый|ую|ое)\\s+будн(?:ий\\s+день|и|юю)|раз\\s+в\\s+будний\\s+день)",
    )
    private val BIWEEKLY_CUE = Regex(
        "(?iu)(?:кажд(?:ые|ую)\\s+(?:(?:2|две)\\s+недели|вторую\\s+неделю)|" +
            "раз\\s+в\\s+(?:2|две)\\s+недели)",
    )
    private val YEARLY_CUE = Regex(
        "(?iu)(?:кажд(?:ый|ого)\\s+год|ежегодно|раз\\s+в\\s+год)",
    )
    private val RECURRENCE_HINT = Regex(
        "(?iu)(?:кажд|ежедневн|еженедельн|ежемесячн|ежегодн|раз\\s+в\\s+(?:день|неделю|месяц|год|" +
            "(?:2|две)\\s+недели)|по\\s+(?:будням|$WEEKDAY_PLURAL|утрам|вечерам|дням|\\d{1,2}\\s*числам)|" +
            "регулярно|постоянно)",
    )
    private val RECURRENCE_PLACEHOLDER = Regex(
        "(?iu)^\\s*(нет|пусто|никогда|однократно|один\\s+раз|none|null|-–—)\\s*$",
    )

    // Приоритет.
    private val URGENT_PRIORITY = Regex(
        "(?iu)(?<![а-яё])(?:срочн[а-яё]*|немедленно|asap|критично|очень\\s+важно|крайне\\s+важно|горит)(?![а-яё])",
    )
    private val HIGH_PRIORITY = Regex(
        "(?iu)(?<![а-яё])(?:важн[а-яё]*|высок(?:ий|ого|ому|им)?\\s+приоритет|" +
            "приоритет[\\s:—-]*высок[а-яё]*|обязательно|непременно|в\\s+первую\\s+очередь)(?![а-яё])",
    )
    private val LOW_PRIORITY = Regex(
        "(?iu)(?<![а-яё])(?:неважно|не\\s+важно|не\\s+срочно|несрочно|" +
            "низк(?:ий|ого|ому|им)?\\s+приоритет|приоритет[\\s:—-]*низк[а-яё]*|" +
            "второстепенно|когда\\s+будет\\s+время|можно\\s+позже)(?![а-яё])",
    )
    private val NORMAL_PRIORITY = Regex(
        "(?iu)(?<![а-яё])(?:обычн(?:ый|ого|ому|ым)?\\s+приоритет|" +
            "приоритет[\\s:—-]*обычн[а-яё]*|средн(?:ий|его)\\s+приоритет)(?![а-яё])",
    )
    private val PRIORITY_CUE = Regex(
        "(?iu)(?:приоритет|важн|срочн|обязательн|непременн|критичн|asap|первую\\s+очередь|" +
            "немедленн|второстепенн|неважно|несрочно|когда\\s+будет\\s+время)",
    )
    private val PRIORITY_PLACEHOLDER = Regex(
        "(?iu)^\\s*(нет|пусто|без\\s+приоритета|none|null|-–—)\\s*$",
    )

    // Маршрутизация: сложный текст отправляем в Qwen.
    private val RELATIVE_CUE = Regex(
        "(?iu)(?<![а-яё])(?:завтра|послезавтра|сегодня|" +
            "(?:на|в)\\s+(?:следующей|этой|следующем|этом)\\s+(?:неделе|месяце|году)|" +
            "в\\s+(?:конце|начале)\\s+(?:дня|недели|месяца)|на\\s+выходных|" +
            "через\\s+(?:(?:\\d{1,3}|пар[уы]|нескольк[оа])\\s+)?" +
            "(?:день|дня|дней|недел[юиь]|недели|недель|месяц|месяца|месяцев|час|часа|часов|минут[уы]?))(?![а-яё])",
    )
    private val VAGUE_TIME_CUE = Regex(
        "(?iu)(?<![а-яё])(?:утром|днем|вечером|ночью|в\\s+полдень|в\\s+полночь|к\\s+вечеру|" +
            "к\\s+обеду|после\\s+обеда|до\\s+обеда|после\\s+работы|перед\\s+сном|" +
            "через\\s+(?:час|полчаса|\\d{1,3}\\s*(?:минут[уы]?|час[а-яё]*)))(?![а-яё])",
    )
    private val LIST_COLON = Regex("(?m)^[^:\\n]{2,70}:\\s*\\S[^\\n]*[,;][^\\n]*\\S\\s*$")
    private val BULLET_LINE = Regex("^\\s*(?:[-–—•*·▪◦]|\\d{1,2}[.)])\\s+\\S")
    private val LIST_START = Regex("(?iu)^\\s*(?:купить|список|чек[- ]?лист|чеклист|сделать)\\b")
    private val WORD = Regex("[\\p{L}\\p{N}]+")

    fun normalize(text: String): String = text.lowercase().replace('ё', 'е')

    fun isOnlyWhen(text: String): Boolean {
        val cleaned = WHITESPACE.replace(text, " ").trim()
        if (cleaned.isEmpty()) return true
        if (WEEKDAY_EXACT.matches(cleaned)) return true
        return stripWhenFragments(cleaned).isBlank()
    }

    /** Убирает из названия/строки даты, время, дни недели и маркеры повторения. */
    fun stripWhenFragments(text: String): String {
        var result = normalizeWhenText(text)
        result = RECURRENCE_FRAGMENT.replace(result, " ")
        result = THROUGH_FRAGMENT.replace(result, " ")
        result = EVERY_DAY_OF_MONTH_FRAGMENT.replace(result, " ")
        result = DAY_OF_MONTH_FRAGMENT.replace(result, " ")
        result = ISO_DATE.replace(result, " ")
        result = NUMERIC_DATE.replace(result, " ")
        result = TEXT_DATE.replace(result, " ")
        result = RELATIVE_PHRASE.replace(result, " ")
        result = RELATIVE_WORD.replace(result, " ")
        result = PREP_WEEKDAY.replace(result, " ")
        result = TIME_WITH_PREP_FRAGMENT.replace(result, " ")
        result = TIME_FRAGMENT.replace(result, " ")
        result = BARE_HOUR_REPLACE.replace(result, " ")
        result = WHITESPACE.replace(result, " ").trim()
        result = result.trim(',', '.', ';', ':', '-', '–', '—', '/', '(', ')').trim()
        return WHITESPACE.replace(result, " ")
    }

    /** Оставляет исходный регистр и «ё» в названии, служебные regex регистронезависимы. */
    private fun normalizeWhenText(text: String): String = text

    fun detectRecurrence(text: String): RecurrenceUnit {
        if (text.isBlank()) return RecurrenceUnit.NONE
        val value = normalize(text)
        return when {
            YEARLY_CUE.containsMatchIn(value) -> RecurrenceUnit.YEARLY
            BIWEEKLY_CUE.containsMatchIn(value) -> RecurrenceUnit.BIWEEKLY
            WEEKDAYS_CUE.containsMatchIn(value) -> RecurrenceUnit.WEEKDAYS
            MONTHLY_CUE.containsMatchIn(value) -> RecurrenceUnit.MONTHLY
            WEEKLY_CUE.containsMatchIn(value) -> RecurrenceUnit.WEEKLY
            DAILY_CUE.containsMatchIn(value) -> RecurrenceUnit.DAILY
            else -> RecurrenceUnit.NONE
        }
    }

    fun parseRecurrenceValue(value: String): RecurrenceUnit {
        if (value.isBlank() || RECURRENCE_PLACEHOLDER.matches(value)) return RecurrenceUnit.NONE
        val v = normalize(value)
        return when {
            v.contains("будн") -> RecurrenceUnit.WEEKDAYS
            v.contains("ежегодн") || v.contains("каждый год") || v.contains("раз в год") ->
                RecurrenceUnit.YEARLY
            v.contains("2 недели") || v.contains("две недели") || v.contains("вторую неделю") ||
                v.contains("биweekly") || v.contains("biweekly") -> RecurrenceUnit.BIWEEKLY
            v.contains("ежедневн") || v.contains("каждый день") || v.contains("каждое утро") ||
                v.contains("каждый вечер") || v.contains("раз в день") -> RecurrenceUnit.DAILY
            v.contains("ежемесячн") || v.contains("каждый месяц") || v.contains("раз в месяц") ||
                v.contains("месяц") || v.contains("числ") -> RecurrenceUnit.MONTHLY
            v.contains("еженедельн") || v.contains("каждую неделю") || v.contains("недел") ||
                v.contains("раз в неделю") || WEEKDAY.containsMatchIn(v) -> RecurrenceUnit.WEEKLY
            v.contains("день") -> RecurrenceUnit.DAILY
            else -> RecurrenceUnit.NONE
        }
    }

    fun resolveRecurrence(fieldValue: String, sourceText: String): RecurrenceUnit {
        val detected = detectRecurrence(sourceText)
        if (detected != RecurrenceUnit.NONE) return detected
        val proposed = parseRecurrenceValue(fieldValue)
        if (proposed == RecurrenceUnit.NONE) return RecurrenceUnit.NONE
        if (sourceText.isBlank()) return proposed
        return if (RECURRENCE_HINT.containsMatchIn(normalize(sourceText))) proposed else RecurrenceUnit.NONE
    }

    fun detectPriority(text: String): TaskPriority? {
        if (text.isBlank()) return null
        val value = normalize(text)
        val withoutLow = LOW_PRIORITY.replace(value, " ")
        if (URGENT_PRIORITY.containsMatchIn(withoutLow)) return TaskPriority.URGENT
        if (HIGH_PRIORITY.containsMatchIn(withoutLow)) return TaskPriority.HIGH
        if (NORMAL_PRIORITY.containsMatchIn(withoutLow)) return TaskPriority.NORMAL
        if (LOW_PRIORITY.containsMatchIn(value)) return TaskPriority.LOW
        return null
    }

    fun parsePriorityValue(value: String): TaskPriority? {
        if (value.isBlank() || PRIORITY_PLACEHOLDER.matches(value)) return null
        val v = normalize(value).trim(' ', '.', ':', '-')
        return when {
            v.contains("срочн") || v.contains("критич") || v.contains("urgent") -> TaskPriority.URGENT
            v.contains("низк") || v.contains("low") || v.contains("неважн") -> TaskPriority.LOW
            v.contains("обычн") || v.contains("средн") || v.contains("normal") -> TaskPriority.NORMAL
            v.contains("высок") || v.contains("важн") || v.contains("high") -> TaskPriority.HIGH
            else -> null
        }
    }

    fun resolvePriority(fieldValue: String, sourceText: String): TaskPriority? {
        val detected = detectPriority(sourceText)
        if (detected != null) return detected
        val proposed = parsePriorityValue(fieldValue) ?: return null
        if (sourceText.isBlank()) return proposed
        return if (PRIORITY_CUE.containsMatchIn(normalize(sourceText))) proposed else null
    }

    fun extractThroughDate(text: String, today: LocalDate): LocalDate? {
        val match = THROUGH.find(text) ?: return null
        val rawCount = match.groupValues[1].lowercase()
        val count = when {
            rawCount.isBlank() -> 1
            rawCount.startsWith("пар") -> 2
            rawCount.startsWith("нескольк") -> 3
            else -> rawCount.toIntOrNull() ?: 1
        }.coerceIn(1, 365)
        val unit = match.groupValues[2].lowercase()
        return when {
            unit.startsWith("д") -> today.plusDays(count.toLong())
            unit.startsWith("недел") -> today.plusWeeks(count.toLong())
            else -> today.plusMonths(count.toLong())
        }
    }

    fun extractWeekdayDate(text: String, today: LocalDate): LocalDate? {
        val match = WEEKDAY.find(text) ?: return null
        val day = weekdayOf(match.groupValues[1]) ?: return null
        val prefix = text.substring(0, match.range.first)
        val isNext = Regex("(?iu)следующ[а-яё]*").containsMatchIn(prefix.takeLast(28)) ||
            Regex("(?iu)через\\s+неделю").containsMatchIn(prefix)
        return if (isNext) {
            today.with(TemporalAdjusters.next(day))
        } else {
            today.with(TemporalAdjusters.nextOrSame(day))
        }
    }

    fun extractDayOfMonthDate(text: String, today: LocalDate): LocalDate? {
        val day = DAY_OF_MONTH.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: EVERY_DAY_OF_MONTH.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        if (day !in 1..31) return null
        val current = YearMonth.of(today.year, today.monthValue)
        val candidate = current.atDay(day.coerceAtMost(current.lengthOfMonth()))
        if (candidate >= today) return candidate
        val next = current.plusMonths(1)
        return next.atDay(day.coerceAtMost(next.lengthOfMonth()))
    }

    fun recurrenceAnchorDate(recurrence: RecurrenceUnit, text: String, today: LocalDate): LocalDate? =
        when (recurrence) {
            RecurrenceUnit.NONE -> null
            RecurrenceUnit.DAILY -> today
            RecurrenceUnit.WEEKLY -> extractWeekdayDate(text, today) ?: today
            RecurrenceUnit.MONTHLY -> extractDayOfMonthDate(text, today) ?: today
            RecurrenceUnit.WEEKDAYS -> ReminderSchedule.firstWeekdayOnOrAfter(today)
            RecurrenceUnit.BIWEEKLY -> extractWeekdayDate(text, today) ?: today
            RecurrenceUnit.YEARLY -> extractYearlyDate(text, today) ?: today
        }

    /** Ближайшая дата «день + месяц» для ежегодного повторения. */
    fun extractYearlyDate(text: String, today: LocalDate): LocalDate? {
        val match = YEARLY_DAY_MONTH.find(text) ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = monthOf(match.groupValues[2]) ?: return null
        if (month !in 1..12) return null
        val current = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
        if (current != null && current >= today) return current
        return runCatching { LocalDate.of(today.year + 1, month, day) }.getOrNull()
    }

    private fun monthOf(stem: String): Int? = when {
        stem.startsWith("январ") -> 1
        stem.startsWith("феврал") -> 2
        stem.startsWith("март") -> 3
        stem.startsWith("апрел") -> 4
        stem.startsWith("ма") -> 5
        stem.startsWith("июн") -> 6
        stem.startsWith("июл") -> 7
        stem.startsWith("август") -> 8
        stem.startsWith("сентябр") -> 9
        stem.startsWith("октябр") -> 10
        stem.startsWith("ноябр") -> 11
        stem.startsWith("декабр") -> 12
        else -> null
    }

    fun extractBareHour(text: String): LocalTime? {
        for (match in BARE_HOUR.findAll(text)) {
            val hour = match.groupValues[1].toIntOrNull() ?: continue
            if (hour in 0..23) return LocalTime.of(hour, 0)
        }
        return null
    }

    private fun weekdayOf(word: String): DayOfWeek? {
        val value = normalize(word)
        return when {
            value.startsWith("понедельник") -> DayOfWeek.MONDAY
            value.startsWith("вторник") -> DayOfWeek.TUESDAY
            value.startsWith("сред") -> DayOfWeek.WEDNESDAY
            value.startsWith("четверг") -> DayOfWeek.THURSDAY
            value.startsWith("пятниц") -> DayOfWeek.FRIDAY
            value.startsWith("суббот") -> DayOfWeek.SATURDAY
            value.startsWith("воскресень") -> DayOfWeek.SUNDAY
            else -> null
        }
    }

    /** Нужно ли отдать текст Qwen: сложные даты, повторы, списки, приоритет, длинный текст. */
    fun shouldUseQwen(text: String): Boolean {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return false
        if (lines.size > 6) return true

        val normalized = normalize(text)
        if (DAILY_CUE.containsMatchIn(normalized) ||
            WEEKLY_CUE.containsMatchIn(normalized) ||
            MONTHLY_CUE.containsMatchIn(normalized) ||
            WEEKDAYS_CUE.containsMatchIn(normalized) ||
            BIWEEKLY_CUE.containsMatchIn(normalized) ||
            YEARLY_CUE.containsMatchIn(normalized)
        ) {
            return true
        }
        if (WEEKDAY.containsMatchIn(normalized)) return true
        if (RELATIVE_CUE.containsMatchIn(normalized)) return true
        if (PRIORITY_CUE.containsMatchIn(normalized)) return true
        if (VAGUE_TIME_CUE.containsMatchIn(normalized)) return true
        if (BARE_HOUR.containsMatchIn(normalized)) return true
        if (LIST_COLON.containsMatchIn(text)) return true
        if (lines.count { BULLET_LINE.containsMatchIn(it) } >= 2) return true
        if (LIST_START.containsMatchIn(normalized)) {
            val words = WORD.findAll(normalized).count()
            if (normalized.contains(" и ") || words >= 4) return true
        }
        return false
    }
}
