package com.snaptask.app.vlm

import java.time.LocalDate
import java.time.LocalTime

/** Связывает факты в пределах одной записи. Конец интервала не открывает следующее событие. */
internal object EventSchedule {
    private const val CLOCK = """(?:[01]?\d|2[0-3]):[0-5]\d"""
    private const val MONTH = """(?:январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-яё]*"""
    private val date = Regex(
        """(?iu)(?<![\d.])(?:\d{4}-\d\d-\d\d|\d{1,2}[./]\d{1,2}(?:[./]\d{2,4})?|\d{1,2}\s+$MONTH(?:\s+\d{4})?)(?!\d)""",
    )
    private val clock = Regex("""(?iu)(?<!\d)($CLOCK)(?!\d)(?:\s*(?:[-–—−]|до|по)\s*($CLOCK)(?!\d))?""")
    private val header = Regex("""(?iu)\b(?:дата|день|время|начало|конец|окончание|учитель|преподаватель|лектор|место|аудитория|кабинет|предмет|дисциплина|занятие|мероприятие|название|событие|тема|врач|специалист|зал|адрес)\b""")
    private val temporal = Regex("""(?iu)^(?:дата|день|время|начало)""")
    private val endColumn = Regex("""(?iu)^(?:конец|окончание)""")
    private val subjectColumn = Regex("""(?iu)^(?:предмет|дисциплина|тема|название|занятие|мероприятие|событие)""")
    private val teacherColumn = Regex("""(?iu)^(?:учитель|лектор|преподаватель)""")
    private val placeColumn = Regex("""(?iu)^(?:место|ауд|каб|зал|адрес)""")
    private val weekday = Regex("""(?iu)^(?:понедельник|вторник|среда|четверг|пятница|суббота|воскресенье)\b""")
    private val dayPart = Regex("""(?iu)^(?:\d{1,2}|$MONTH|20\d\d)\.?(?:\s|$)""")
    private val teacher = Regex(
        """(?iu)\b(?:учитель|лектор|преподаватель)\s*[:–—-]?\s*""" +
            """([а-яё-]{2,}(?:\s+(?!(?:ауд|каб|место|зал|дата|время))[а-яё-]{2,}){0,2}(?:\s+[а-яё]\.?\s*[а-яё]\.?)?)""",
    )
    private val room = Regex("""(?iu)\b(ауд(?:итори[яию])?|каб(?:инет)?|зал|комната|офис)\.?\s*[:№]?\s*([а-яa-z]?-?\d{1,4}[а-яa-z]?)\b""")
    private val person = Regex("""(?iu)^[а-яё-]{2,}(?:\s+[а-яё-]{2,}){0,2}(?:\s+[а-яё]\.?\s*[а-яё]\.?)?$""")
    private val alternatives = Regex("""(?iu)\b(?:или|либо|возможно|ориентировочно)\b""")
    private val roomNumber = Regex("""(?iu)^[а-яa-z]?-?\d{1,4}[а-яa-z]?$""")
    private val endLabel = Regex("""(?iu)^(?:конец|окончание|до)\s*[:–—-]?\s*""")

    data class Span(val start: LocalTime, val end: LocalTime?)

    data class Row(
        val date: LocalDate?,
        val start: LocalTime,
        val end: LocalTime?,
        val title: String?,
        val teacher: String?,
        val place: String?,
        val evidence: String,
    ) {
        fun summary(endTime: LocalTime?): String {
            val who = teacher?.let { "Преподаватель: $it" }
            val where = place?.let { EventValidation.sentenceCase(it) }
            val whenText = endTime?.let { "$start–$it" }
            val details = listOfNotNull(where, whenText).joinToString(", ")
            return listOfNotNull(who, details.takeIf { it.isNotBlank() })
                .joinToString(" ") { it.trimEnd('.', ' ') + "." }
        }
    }

    fun dates(text: String, today: LocalDate) = date.findAll(text)
        .mapNotNull { EventParser.extractDateValue(it.value, today) }.distinct().toList()

    fun times(text: String): List<Span> = clock.findAll(text).map { match ->
        val start = LocalTime.parse(match.groupValues[1].padStart(5, '0'))
        val end = match.groups[2]?.value?.let { LocalTime.parse(it.padStart(5, '0')) }
        Span(start, end?.takeIf { it > start })
    }.toList()

    fun ambiguous(text: String): Boolean =
        text.lineSequence().any { line ->
            alternatives.containsMatchIn(line) && (clock.containsMatchIn(line) || date.containsMatchIn(line))
        }

    private fun headers(line: String): List<String>? {
        if (line.any(Char::isDigit)) return null
        val labels = if ('|' in line) line.split('|').map(String::trim)
        else header.findAll(line).map { it.value }.toList()
        return labels.takeIf {
            it.size >= 2 && it.any(temporal::containsMatchIn) &&
                it.count { label -> header.containsMatchIn(label) } >= 2
        }
    }

    /** В старом OCR ячейки могли чередоваться построчно: «суббота Фамилия», «19 Имя», … */
    private fun restoreColumns(lines: List<String>): List<String> {
        val output = ArrayList<String>()
        var hasTeacher = false
        var index = 0
        while (index < lines.size) {
            val line = lines[index++]
            val labels = headers(line)
            if (labels != null) hasTeacher = labels.any(teacherColumn::containsMatchIn)
            if (hasTeacher && '|' !in line && weekday.containsMatchIn(line) && !clock.containsMatchIn(line)) {
                val parts = mutableListOf(weekday.find(line)!!.value)
                val names = mutableListOf(line.substringAfter(' ', ""))
                while (index < lines.size && parts.size < 8) {
                    val next = lines[index]
                    if (clock.containsMatchIn(next)) {
                        parts += next
                        index++
                        break
                    }
                    val fragment = dayPart.find(next) ?: break
                    parts += fragment.value.trim()
                    names += next.removeRange(fragment.range)
                    index++
                }
                output += parts.joinToString(" ") + " | " + names.filter(String::isNotBlank).joinToString(" ")
            } else {
                output += line
            }
        }
        return output
    }

    /** В дни без даты не подставляем «сегодня»; шапка действует только до следующей даты. */
    fun rows(source: String, today: LocalDate): List<Row> {
        val spans = times(source)
        if (spans.isEmpty()) return emptyList()
        val lines = restoreColumns(source.lines())
        val table = lines.any { headers(it) != null }
        val hasTeacher = teacher.containsMatchIn(source)
        if (!table && spans.size == 1 && spans.single().end == null && !hasTeacher) return emptyList()
        val result = ArrayList<Row>()
        var labels = emptyList<String>()
        var currentDate: LocalDate? = null
        var dateText = ""
        var heading = ""
        var inheritedTeacher: String? = null
        var inheritedRoom: String? = null
        for (line in lines) {
            val columns = headers(line)
            if (columns != null) {
                labels = columns
                continue
            }
            val explicitDates = dates(line, today)
            if (ambiguous(line) || explicitDates.size > 1) {
                currentDate = null
                dateText = ""
                continue
            }
            val explicit = explicitDates.singleOrNull()
            val relative = if (explicit == null && !date.containsMatchIn(line)) EventParser.extractDateValue(line, today) else null
            val rowDate = explicit ?: relative
            if (rowDate != null || date.containsMatchIn(line)) {
                currentDate = rowDate
                dateText = date.find(line)?.value ?: line.substringBefore('|').trim()
            }
            val cells = line.split('|').map(String::trim)
            fun field(label: Regex): String? {
                val index = labels.indexOfFirst { label.containsMatchIn(it) }
                return cells.getOrNull(index)?.takeIf(String::isNotBlank)
            }
            val rowTeacher = normalizeTeacher(
                field(teacherColumn) ?: teacher.find(line)?.groupValues?.get(1),
            )
            val rowRoom = place(field(placeColumn), labels.firstOrNull { placeColumn.containsMatchIn(it) }, line)
            val rowTimes = times(line)
            if (rowTimes.isEmpty()) {
                if (rowTeacher != null) inheritedTeacher = rowTeacher
                if (rowRoom != null) inheritedRoom = rowRoom
                if (rowTeacher == null && rowRoom == null && '|' !in line &&
                    !weekday.containsMatchIn(line) && EventValidation.semanticTitle(line, line) != null
                ) heading = line
                continue
            }
            if (endLabel.containsMatchIn(line)) {
                val old = result.lastOrNull() ?: continue
                val end = rowTimes.singleOrNull()?.start ?: continue
                if (old.end == null && old.date == currentDate && end > old.start) {
                    result[result.lastIndex] = old.copy(end = end, evidence = old.evidence + "\n" + line)
                }
                continue
            }
            val labelledEnd = field(endColumn)?.let { times(it).singleOrNull()?.start }
            val intervals = when {
                labelledEnd != null && rowTimes.size == 2 -> {
                    val start = rowTimes.first().start
                    listOf(Span(start, labelledEnd.takeIf { it > start }))
                }
                rowTimes.size > 1 && rowTimes.any { it.end == null } -> continue
                else -> rowTimes
            }
            val rawSubject = field(subjectColumn) ?: if (labels.isEmpty()) {
                cells.asSequence().map {
                    clock.replace(it, " ").replace(teacher, " ").replace(room, " ")
                        .replace(Regex("""(?iu)\b(?:с|в|до|по|начало|время|дата)\s*[:.,-]?\s*$"""), "")
                }.firstOrNull { EventValidation.semanticTitle(it, line) != null }
            } else null
            val name = rowTeacher ?: inheritedTeacher
            val where = rowRoom ?: inheritedRoom
            val evidence = listOfNotNull(heading, dateText, line, name, where).filter(String::isNotBlank)
                .distinct().joinToString("\n")
            val title = rawSubject?.let { EventValidation.semanticTitle(it, evidence) }
                ?: EventValidation.semanticTitle(heading, evidence)
            for (interval in intervals) {
                result += Row(currentDate, interval.start, interval.end, title, name, where, evidence)
            }
        }
        return result
    }

    private fun normalizeTeacher(value: String?): String? {
        val name = value?.trim(' ', ',', ';', '_') ?: return null
        if (name.length !in 3..72 || !person.matches(name) || header.containsMatchIn(name)) return null
        return name.split(' ').filter(String::isNotEmpty).joinToString(" ") {
            if (it.contains('.')) it.uppercase() else it.lowercase().replaceFirstChar(Char::titlecase)
        }
    }

    private fun place(cell: String?, label: String?, line: String): String? {
        if (cell != null && roomNumber.matches(cell)) {
            return when {
                label?.startsWith("ауд", true) == true -> "Аудитория $cell"
                label?.startsWith("каб", true) == true -> "Кабинет $cell"
                label?.startsWith("зал", true) == true -> "Зал $cell"
                else -> "Место: $cell"
            }
        }
        val match = room.find(cell ?: line)
        if (match != null) {
            val type = match.groupValues[1].lowercase()
            val number = match.groupValues[2]
            return when {
                type.startsWith("ауд") -> "Аудитория $number"
                type.startsWith("каб") -> "Кабинет $number"
                else -> "$type $number"
            }
        }
        return cell?.takeIf { it.length in 2..60 && !EventValidation.isDump(it, line) && !clock.containsMatchIn(it) }
    }
}
