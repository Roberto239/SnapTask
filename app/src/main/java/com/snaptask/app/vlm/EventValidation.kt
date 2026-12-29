package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.ocr.OcrLayout
import java.time.LocalDate

/** Последняя проверка полей для обоих маршрутов. Не требует Android, сети или часов устройства. */
object EventValidation {
    private const val TITLE_LIMIT = 72
    private const val DESCRIPTION_LIMIT = 220
    private val words = Regex("""[\p{L}]+|\d+""")
    private val spaces = Regex("""\s+""")
    private val labelChain = Regex(
        """(?iu)\b(?:дата|время|учитель|преподаватель|место|пациент|услуга|название|описание|""" +
            """категория|приоритет|чек-лист|повторение|начало|окончание)\b\s*:?""",
    )
    private val junk = Regex(
        """(?iu)(?:^пусто$|^нет$|^null$|^none$|\|{1,2}|<\||https?\s*:|www\.|""" +
            """(?:главная|назад|меню|профиль|войти)\s+(?:главная|профиль|поиск|настройки|назад|меню)|""" +
            """\bдата\s+назначения\b|^предстоящие\s+|^вы не можете|^записаться$|^запись завершена|""" +
            """^ответ[: ]|^извлеки|^игнорируй|^системное сообщение)""",
    )
    private val lab = Regex("""(?iu)\bзащит[аыуе]\s+(?:лаб(?:\.|ы|у|ок|ораторн[а-яё]*)?|л\.?\s*р\.?)(?![а-яё])""")
    private val priorityPrefix = Regex("""(?iu)^(?:не\s+срочно|срочно|важно|обязательно)\s*[:,!–—-]?\s+""")
    private val weekday = Regex("""(?iu)^(?:понедельник|вторник|среда|четверг|пятница|суббота|воскресенье)\b[ ,]*""")
    private val leadingPreposition = Regex("""(?iu)^(?:(?:в|во|на|к|с|со|до|по|за|о|об|от)\s+)+""")
    private val meta = Regex(
        """(?iu)^(?:дата|время|день|название|место|услуга|вид|фио|отделение|начало|окончание|""" +
            """преподаватель|учитель|группа|предмет|дисциплина|комментарий|примечание|пациент|врач пациент|""" +
            """понедельник|вторник|среда|четверг|пятница|суббота|воскресенье|событие с фотографии)$""",
    )
    private val teacherLabel = Regex("""(?iu)^(?:преподаватель|учитель|лектор)\b""")
    private val generic = Regex(
        """(?iu)^(?:объявление|внимание|приглашение|афиша|расписание (?:занятий|лекций|встреч)|""" +
            """(?:электронный |входной )?билет|информация|уважаемые (?:жители|родители|студенты))[\s!:.,]*$""",
    )
    internal fun isHeading(line: String): Boolean = generic.matches(line.trim())

    private val seat = Regex("""(?iu)\bряд\s*[:№]?\s*\d+\s*[,| ]*\s*место\s*[:№]?\s*\d+\b""")
    private val venue = Regex(
        """(?iu)(?:^|\s)(?:ул\.|улица|проспект|пр-т|пер\.|площадь)\s*[^|]{2,52}?[ ,]+\d{1,4}[а-я]?\b""",
    )
    private val ticketEvent = Regex(
        """(?iu)^(?:концерт|спектакль|фестиваль|матч|турнир|выставка|лекция|соревнования|""" +
            """по [а-яё -]+ среди)\b""",
    )
    private val sentenceBreak = Regex("""[!?] +|(?<=[а-яёa-z]{3})\. +(?=[А-ЯЁA-Z])""")
    private val quantity = Regex("""\d+""")
    private val detailStart = Regex("""(?iu)^(?:взять|с собой|принести|адрес|кабинет|ауд\.?|зал|место|этаж)\b""")
    private val actionStart = Regex("""(?iu)^(?:взять|с собой|принести|подготовить|не забыть)\b""")
    private val temporalCue = Regex(
        """(?iu)\b(?:сегодня|завтра|послезавтра|понедельник[а-яё]*|вторник[а-яё]*|сред[ауые]|""" +
            """четверг[а-яё]*|пятниц[а-яё]*|суббот[а-яё]*|воскресень[а-яё]*|через|числа|число)\b""",
    )

    fun sanitize(event: EventExtraction, ocrText: String): EventExtraction {
        val source = OcrLayout.clean(ocrText.take(24_000))
        // Для относительных дат точка отсчёта известна вызывающему парсеру, не этому фильтру.
        val reference = event.date ?: LocalDate.of(2000, 1, 1)
        val slots = EventSchedule.rows(source, reference).distinctBy { it.date to it.start }
        val row = slots.filter { it.start == event.time }
            .let { matches -> matches.singleOrNull { it.date == event.date } ?: matches.singleOrNull() }
        val times = EventSchedule.times(source)
        val time = event.time?.takeIf { proposed ->
            if (times.isEmpty()) EventParser.extractTimeValue(source) == proposed
            else slots.any { it.start == proposed } || times.any { it.start == proposed }
        }
        val end = event.endTime?.takeIf { proposed ->
            time != null && proposed > time &&
                (if (row != null) row.end == proposed else times.any { it.start == time && it.end == proposed })
        }
        val recurrence = event.recurrence.takeIf { EventHeuristics.detectRecurrence(source) == it }
            ?: RecurrenceUnit.NONE
        val date = event.date?.takeIf { proposed ->
            val explicit = EventSchedule.dates(source, proposed)
            if (explicit.isNotEmpty()) proposed in explicit
            else recurrence != RecurrenceUnit.NONE || temporalCue.containsMatchIn(source) ||
                EventHeuristics.extractDayOfMonthDate(source, proposed) == proposed
        }
        val evidence = row?.evidence ?: source
        val seatInfo = if (slots.size <= 1) seat.find(evidence)?.value else null
        val lines = evidence.lines()
        val subject = if (seatInfo == null) null else lines.filter { ticketEvent.containsMatchIn(it) }
            .mapNotNull { semanticTitle(it, evidence) }.singleOrNull()
        val title = subject ?: semanticTitle(row?.title ?: event.title, evidence)
            ?: sourceTitle(evidence)
            ?: if (event.checklist.isNotEmpty()) "Список дел" else "Событие с фотографии"
        val proposed = event.description.trim()
        // Общие детали допустимы для одной записи. В расписании они должны относиться к её строке.
        val detailSource = if (slots.size > 1) evidence else source
        val detail = proposed.takeIf {
            it.isNotBlank() && !isDump(it, detailSource) && grounded(it, detailSource) &&
                it.trimEnd('.', ' ').lowercase() != title.lowercase() &&
                sentenceBreak.findAll(it).count() <= 1
        }
        val structured = row?.summary(end)
        val address = if (seatInfo == null) null else lines.firstNotNullOfOrNull { line ->
            if (line.contains("юр.", true) || line.contains("юридический", true)) return@firstNotNullOfOrNull null
            val match = venue.find(line) ?: return@firstNotNullOfOrNull null
            val prefix = line.take(match.range.first).trim(' ', ',')
            val name = Regex("[«\"]([^»\"]{2,42})[»\"]").find(prefix)?.groupValues?.get(1)
            listOfNotNull(name, match.value.trim()).joinToString(", ")
        }
        val summary = when {
            !structured.isNullOrEmpty() -> structured
            seatInfo != null && address != null -> sentence(address) + " " + sentence(seatInfo)
            detail != null -> sentence(detail)
            else -> detailSource.lineSequence().filter { detailStart.containsMatchIn(it) && !isDump(it, detailSource) }
                .firstOrNull { !it.equals(title, true) }?.let(::sentence).orEmpty()
        }
        val action = detailSource.lineSequence().firstOrNull {
            actionStart.containsMatchIn(it) && it.any(Char::isWhitespace) && !isDump(it, detailSource) &&
                EventSchedule.times(it).isEmpty() && !it.equals("С собой", ignoreCase = true) &&
                !it.equals(title, true) && !summary.contains(it.trimEnd('.'), ignoreCase = true)
        }
        val description = if (summary.isNotBlank() && action != null && event.checklist.isEmpty()) {
            "$summary ${sentence(action)}".takeIf { it.length <= DESCRIPTION_LIMIT } ?: summary
        } else summary
        val checklist = event.checklist.filter {
            it.isNotBlank() && it.length <= 96 && !isDump(it, source) && grounded(it, source)
        }.distinct().take(24)
        return event.copy(
            title = title, description = description, date = date, time = time, endTime = end,
            priority = event.priority?.takeIf { it == EventHeuristics.detectPriority(source) },
            recurrence = recurrence, checklist = checklist,
        )
    }

    /** Длинные дословные куски и склейка нескольких строк не считаются пересказом. */
    internal fun isDump(text: String, source: String): Boolean {
        if (text.isBlank()) return false
        if (text.length > DESCRIPTION_LIMIT || text.any { it.isISOControl() } ||
            junk.containsMatchIn(text) || OcrLayout.isNoise(text) || labelChain.findAll(text).count() >= 3
        ) return true
        val tokens = tokens(text)
        if (tokens.size < 7) return false
        val full = tokens(source).joinToString(" ")
        val grams = tokens.windowed(4)
        val copied = grams.count { full.contains(it.joinToString(" ")) }
        if (copied * 4 >= grams.size * 3) return true
        val phrases = source.lineSequence().map { it.trim() }.filter { it.length >= 5 }
            .count { text.contains(it, ignoreCase = true) }
        return phrases >= 3 || tokens.size > 34
    }

    internal fun semanticTitle(raw: String, evidence: String): String? {
        if (lab.containsMatchIn(evidence) && (lab.containsMatchIn(raw) || isDump(raw, evidence))) {
            return "Защита лабораторной работы"
        }
        if (raw.length > 120 || isDump(raw, evidence)) return null
        val title = EventHeuristics.stripWhenFragments(raw)
            .replace(weekday, "").replace(priorityPrefix, "")
            .replace(leadingPreposition, "")
            .trim(' ', '«', '»', '"', ',', ':', '-', '–', '—', '.')
        if (title.length !in 2..TITLE_LIMIT || title.count(Char::isLetter) < 2 ||
            meta.matches(title) || isHeading(title) || teacherLabel.containsMatchIn(title) || OcrLayout.isNoise(title) ||
            labelChain.findAll(title).count() > 1 || !grounded(title, evidence)
        ) return null
        return sentenceCase(title)
    }

    internal fun sourceTitle(source: String): String? {
        if (lab.containsMatchIn(source)) return "Защита лабораторной работы"
        return source.lineSequence().filterNot { it.contains('|') || detailStart.containsMatchIn(it) }
            .mapNotNull { semanticTitle(it, source) }.firstOrNull()
    }

    private fun tokens(text: String) = words.findAll(EventHeuristics.normalize(text)).map { it.value }.toList()

    private fun grounded(text: String, source: String): Boolean {
        if (source.isBlank()) return false
        val available = tokens(source).toSet()
        if (quantity.findAll(text).any { it.value !in available }) return false
        val significant = tokens(text).filter { it.length >= 3 && it.any(Char::isLetter) }
        if (significant.isEmpty()) return text.lowercase() in source.lowercase()
        return significant.all { token ->
            token in available || (token.length >= 5 && available.any { it.startsWith(token.take(5)) }) ||
                (token == "прием" && available.any { it.startsWith("врач") }) ||
                (token == "врач" && available.any { it.startsWith("врач") })
        }
    }

    internal fun sentenceCase(text: String): String {
        val clean = spaces.replace(text.trim(), " ")
        // Сохраняем аббревиатуры и имена; сплошной верхний регистр заголовка нормализуем.
        val normalized = if (clean.length > 6 && clean.none(Char::isLowerCase)) {
            clean.split(' ').joinToString(" ") { if (it.length <= 3) it else it.lowercase() }
        } else clean
        return normalized.replaceFirstChar { it.titlecase() }
    }

    private fun sentence(text: String) = sentenceCase(text).let { if (it.last() in ".!?") it else "$it." }
}
