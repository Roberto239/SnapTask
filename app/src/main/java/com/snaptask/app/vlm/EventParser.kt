package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import java.time.LocalDate
import java.time.LocalTime

/**
 * Разбирает ответ языковой модели («Название / Описание / Дата / Время / Категория /
 * Приоритет / Повторение / Чек-лист») и проверяет его по исходному тексту.
 *
 * Простые короткие заметки (до 6 строк) разбираются без модели: строки идут в том
 * порядке, в котором их видит пользователь. Сложные короткие заметки (повторы,
 * относительные даты, списки) разбирает Qwen, а парсер проверяет и применяет поля.
 */
object EventParser {

    data class ParsedEvent(
        val title: String,
        val description: String,
        val date: LocalDate?,
        val time: LocalTime?,
        val category: String? = null,
        val priority: TaskPriority? = null,
        val recurrence: RecurrenceUnit = RecurrenceUnit.NONE,
        val checklist: List<String> = emptyList(),
    )

    val DEFAULT_CATEGORIES = listOf("Учёба", "Работа", "Дом", "Покупки", "Финансы")

    /** Чистая часть конвейера снимка, включая проверку строк модели «номер|название|детали». */
    fun parseEvents(
        ocrText: String,
        context: ExtractionContext = ExtractionContext(),
        modelText: String = "",
    ): List<EventExtraction> = EventPlan.from(ocrText, context).complete(modelText)

    private data class PlaceDetails(
        val facility: String?,
        val address: String?,
        val streetName: String?,
    ) {
        val text: String?
            get() = listOfNotNull(facility, address).takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private data class FallbackEvent(
        val title: String,
        val description: String,
    )

    private val FIELD = Regex(
        "(?iu)^\\s*(название|описание|дата|время|категория|приоритет|повторение|" +
            "чек[- ]?лист|чеклист|список дел)\\s*[:\\-–—]?\\s*(.*)$",
    )
    private val PLACEHOLDER_VALUE = Regex(
        "(?iu)^\\s*(пусто|нет|отсутствует|none|null|-–—)\\s*$",
    )
    private val COMPLETE_FIELDS = listOf(
        "название", "описание", "дата", "время",
        "категория", "приоритет", "повторение", "чек-лист",
    )
    private val NUMERIC_DATE = Regex("(?<!\\d)(\\d{1,2})[./](\\d{1,2})(?:[./](\\d{2,4}))?(?!\\d)")
    private val ISO_DATE = Regex("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
    private val TEXT_DATE = Regex(
        "(?iu)(?<!\\d)(\\d{1,2})\\s+" +
            "(январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-яё]*" +
            "(?:\\s+(\\d{4})(?:\\s*(?:г\\.?|года))?)?",
    )
    private val RELATIVE_DATE = Regex("(?iu)\\b(послезавтра|завтра|сегодня)\\b")
    private val TIME = Regex("(?<!\\d)(\\d{1,2}):(\\d{2})(?!\\d)")
    private val DOT_TIME = Regex("(?<!\\d)(\\d{1,2})\\.(\\d{2})(?!\\d)")
    private val TIME_WITH_PREPOSITION = Regex(
        "(?iu)(?:^|[\\s(])(?:в|во|к|до)\\s+(\\d{1,2})[:.](\\d{2})(?!\\d|[./]\\d)",
    )
    private val DATE_LABEL = Regex(
        "(?iu)^\\s*(дата(?:\\s+назначения)?|когда|начало|срок)\\s*[:\\-–—]?\\s*(.+)$",
    )
    private val TIME_LABEL = Regex(
        "(?iu)^\\s*(время|начало|дата(?:\\s+назначения)?)\\s*[:\\-–—]?\\s*(.+)$",
    )
    private val DOCTOR = Regex(
        "(?iu:врач)(?:\\s*[:\\-–]\\s*|\\s+)([А-ЯЁ][а-яё-]+)\\s+([А-ЯЁ])\\.?\\s*([А-ЯЁ])\\.?",
    )
    private val DOCTOR_NAME = Regex(
        "([А-ЯЁ][а-яё-]+)\\s+([А-ЯЁ])\\.?\\s*([А-ЯЁ])\\.?",
    )
    private val WHITESPACE = Regex("\\s+")
    private val LEADING_RECEIPT = Regex("(?iu)^При[её]м\\b")
    private val LEADING_DOCTOR = Regex("(?iu)^Приём\\s+врача\\b")
    private val SERVICE_DOCTOR = Regex("(?iu)^При[её]м\\b.*?\\bврача[-\\s]+([а-яё]+)")
    private val SERVICE_ROW = Regex("(?iu)^\\s*услуга\\s*[:\\-–]?\\s*(.+)$")
    private val PLACE_ROW = Regex("(?iu)^\\s*отделени[ея]\\s*(?:/\\s*кабинет)?\\s*[:\\-–]?\\s*(.+)$")
    private val FACILITY = Regex("([А-ЯЁ][а-яё-]+\\s+[Оо]тделение)")
    private val ADDRESS = Regex(
        "(?iu:(пр\\.|проспект|ул\\.|улица|пер\\.|переулок|б-р|бульвар|ш\\.|шоссе|наб\\.|набережная|пл\\.|площадь))" +
            "\\s*([А-ЯЁ][а-яё-]+(?:\\s+[А-ЯЁ][а-яё-]+)?)\\s*,?\\s*(\\d+[А-Яа-я]?)" +
            "(?:(?:\\s*[)/]\\s*|\\s+)(\\d+[А-Яа-я]?))?",
    )
    private val NOISE = Regex(
        "(?iu)(записать пациента|запись завершена|записан на услугу|обычн[а-яё]*|уведомление|" +
            "регистратура|талон на прием|распечат|печать:|пациент прошел|амбулаторн|" +
            "https?://|www\\.|\\.ru/|\\.com/)",
    )
    private val FIELD_LABEL = Regex(
        "(?iu)^\\s*(название|описание|событие|встреча|услуга|отделение\\s*/\\s*кабинет|" +
            "отделение|кабинет|врач|специалист|место|адрес|дата(?:\\s+назначения)?|время|начало|срок)" +
            "\\s*[:\\-–—]\\s*",
    )
    private val ONLY_LABEL = Regex(
        "(?iu)^\\s*(услуга|вид|отделение(?:\\s*/\\s*кабинет)?|кабинет|врач|пациент|" +
            "дата(?:\\s+назначения)?|время|место|адрес)\\s*$",
    )
    private val CABINET_NUMBER = Regex(
        "(?iu)(?:кабинет|каб\\.?|офис|аудитори[яю]|комната|зал)\\s*№?\\s*(\\d{1,4})|" +
            "(?<!\\d)(\\d{1,4})\\s*(?:кабинет|каб\\.?|офис|аудитори[яю]|комната)",
    )
    private val WEEKDAY = Regex(
        "(?iu)^\\s*(понедельник|вторник|сред[ау]|четверг|пятниц[ау]|суббот[ау]|воскресенье)\\s*$",
    )
    private val ONLY_PREPOSITION = Regex("(?iu)^\\s*(в|во|на)\\s*$")
    private val DATE_NOISE = Regex("(?iu)\\bдата(?:\\s+назначения)?\\b")
    private val MATCH_TOKEN = Regex("[\\p{L}\\p{N}]+")
    private val STOP_WORDS = setOf(
        "и", "в", "на", "у", "с", "по", "для", "от", "до", "не", "к", "о", "об", "за", "из",
        "или", "а", "но", "же", "бы", "что", "это", "как", "при", "над", "под", "без", "через",
    )

    fun parse(
        rawText: String,
        ocrText: String,
        today: LocalDate = LocalDate.now(),
        categories: List<String> = DEFAULT_CATEGORIES,
        trustModelForShortNotes: Boolean = false,
    ): ParsedEvent {
        val fields = parseFields(rawText)
        val recurrence = EventHeuristics.resolveRecurrence(
            fieldValue = fields["повторение"].orEmpty(),
            sourceText = ocrText,
        )
        val anchorDate = EventHeuristics.recurrenceAnchorDate(recurrence, ocrText, today)
        // Модель не может добавить ни дату, ни время, которых не было в источнике.
        val date = extractDateFromOcr(ocrText, today) ?: anchorDate
        val time = extractTimeFromOcr(ocrText)

        val doctor = findDoctor(ocrText)
        val place = extractPlace(ocrText)
        val listStructure = ChecklistExtractor.extractTextList(ocrText)
        val fallback = fallbackEvent(ocrText, listStructure)
        val shortNote = isShortNote(ocrText)
        val useModelText = !shortNote || trustModelForShortNotes
        val title = if (useModelText) {
            buildTitle(fields["название"].orEmpty(), fallback, ocrText)
        } else {
            normalizeTitle(fallback.title)
        }
        val description = buildDescription(
            modelDescription = if (useModelText) {
                cleanModelValue(fields["описание"].orEmpty())
            } else {
                fallback.description
            },
            fallback = fallback,
            doctor = doctor,
            place = place,
            ocrText = ocrText,
        )
        val category = EventCategories.resolve(
            fieldValue = fields["категория"].orEmpty(),
            sourceText = ocrText,
            categories = categories,
        )
        val priority = EventHeuristics.resolvePriority(
            fieldValue = fields["приоритет"].orEmpty(),
            sourceText = ocrText,
        )
        val checklist = resolveChecklist(fields["чек-лист"].orEmpty(), ocrText, listStructure)
        return ParsedEvent(
            title = title,
            description = description,
            date = date,
            time = time,
            category = category,
            priority = priority,
            recurrence = recurrence,
            checklist = checklist,
        )
    }

    /**
     * Короткую заметку можно разобрать без языковой модели, если в ней нет
     * сложных конструкций (повторов, относительных дат, списков, приоритета).
     */
    fun isShortNote(ocrText: String): Boolean {
        val lines = ocrText.lines().count { it.isNotBlank() }
        return lines in 1..6
    }

    /** Гибридный маршрут: Qwen вызывается только для сложных текстов. */
    fun shouldUseQwen(ocrText: String): Boolean = EventHeuristics.shouldUseQwen(ocrText)

    /** Разбор даты из произвольной фразы (используется голосовым редактированием). */
    fun extractDateValue(text: String, today: LocalDate): LocalDate? = extractDate(text, today)

    /** Разбор времени из произвольной фразы (используется голосовым редактированием). */
    fun extractTimeValue(text: String): LocalTime? = extractTime(text)

    fun hasAllFields(rawText: String): Boolean {
        val fields = parseFields(rawText)
        return listOf("название", "описание", "дата", "время").all { !fields[it].isNullOrBlank() }
    }

    /** Все 8 полей ответа модели присутствуют — можно останавливать генерацию. */
    fun hasCompleteAnswer(rawText: String): Boolean {
        val fields = parseFields(rawText)
        if (!COMPLETE_FIELDS.all { fields.containsKey(it) }) return false
        return fields["название"].orEmpty().isNotBlank() ||
            fields["описание"].orEmpty().isNotBlank()
    }

    private fun resolveChecklist(
        fieldValue: String,
        ocrText: String,
        structure: ChecklistExtractor.TextList,
    ): List<String> {
        val fromModel = ChecklistExtractor.parseFieldChecklist(fieldValue, ocrText)
        if (fromModel.isNotEmpty()) return fromModel
        return structure.items
    }

    private fun cleanModelValue(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || PLACEHOLDER_VALUE.matches(trimmed.trim('.', ';', ':'))) return ""
        return trimmed
    }

    private fun parseFields(rawText: String): Map<String, String> {
        val fields = LinkedHashMap<String, StringBuilder>()
        var current: String? = null
        for (rawLine in rawText.lines()) {
            val line = rawLine
                .replace("**", "")
                .replace("`", "")
                .trim()
                .trimStart('-', '*', '•', '#')
                .trim()
            if (line.isEmpty()) continue
            val match = FIELD.matchEntire(line)
            if (match != null) {
                current = canonicalFieldKey(match.groupValues[1])
                fields[current] = StringBuilder(match.groupValues[2].trim().trim('*', ' ', ':'))
            } else if (current != null) {
                val builder = fields.getValue(current)
                if (builder.isNotEmpty()) {
                    builder.append(if (current == "чек-лист") "; " else " ")
                }
                builder.append(line)
            }
        }
        val result = fields.mapValues { clean(it.value.toString()) }
        if (result.values.none { it.isNotBlank() }) {
            val lines = rawText.lines().map { clean(it) }.filter { it.isNotBlank() }
            if (lines.isNotEmpty()) {
                return mapOf(
                    "название" to lines.first(),
                    "описание" to lines.drop(1).joinToString(" "),
                )
            }
        }
        return result
    }

    private fun canonicalFieldKey(raw: String): String {
        val value = raw.lowercase().replace('ё', 'е')
        return when {
            value.startsWith("чек") || value.startsWith("список дел") -> "чек-лист"
            value.startsWith("категор") -> "категория"
            value.startsWith("приорит") -> "приоритет"
            value.startsWith("повтор") -> "повторение"
            value.startsWith("назв") -> "название"
            value.startsWith("опис") -> "описание"
            value.startsWith("дат") -> "дата"
            value.startsWith("врем") -> "время"
            else -> value
        }
    }

    private fun extractDateFromOcr(ocrText: String, today: LocalDate): LocalDate? {
        val lines = ocrText.lines().map { clean(it) }.filter { it.isNotEmpty() }

        // Сначала подписанные даты: «Дата назначения», «Когда», «Начало».
        for (line in lines) {
            val match = DATE_LABEL.matchEntire(line) ?: continue
            extractDate(match.groupValues[2], today)?.let { return it }
        }

        // Затем полные даты с годом — они надёжнее коротких.
        ISO_DATE.findAll(ocrText).forEach { match ->
            parseIsoDate(match)?.let { return it }
        }
        NUMERIC_DATE.findAll(ocrText).forEach { match ->
            if (match.groupValues[3].isNotBlank()) {
                parseNumericDate(match, today)?.let { return it }
            }
        }

        // Текстовые даты: «29 декабря», «6 января 2027».
        TEXT_DATE.findAll(ocrText).forEach { match ->
            parseTextDate(match, today)?.let { return it }
        }

        // Короткие числовые даты без года.
        NUMERIC_DATE.findAll(ocrText).forEach { match ->
            if (match.groupValues[3].isBlank()) {
                parseNumericDate(match, today)?.let { return it }
            }
        }

        EventHeuristics.extractThroughDate(ocrText, today)?.let { return it }
        RELATIVE_DATE.find(ocrText)?.let { match ->
            return relativeDate(match.groupValues[1], today)
        }
        EventHeuristics.extractWeekdayDate(ocrText, today)?.let { return it }
        EventHeuristics.extractDayOfMonthDate(ocrText, today)?.let { return it }
        return null
    }

    private fun extractDate(text: String, today: LocalDate): LocalDate? {
        if (text.isBlank()) return null
        ISO_DATE.find(text)?.let { match -> return parseIsoDate(match) }
        NUMERIC_DATE.findAll(text).forEach { match ->
            parseNumericDate(match, today)?.let { return it }
        }
        TEXT_DATE.findAll(text).forEach { match ->
            parseTextDate(match, today)?.let { return it }
        }
        EventHeuristics.extractThroughDate(text, today)?.let { return it }
        RELATIVE_DATE.find(text)?.let { match ->
            return relativeDate(match.groupValues[1], today)
        }
        EventHeuristics.extractWeekdayDate(text, today)?.let { return it }
        EventHeuristics.extractDayOfMonthDate(text, today)?.let { return it }
        return null
    }

    private fun parseIsoDate(match: MatchResult): LocalDate? {
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (year !in 1900..2200) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseNumericDate(match: MatchResult, today: LocalDate): LocalDate? {
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val yearText = match.groupValues[3]
        if (yearText.isBlank()) return resolveYear(day, month, today)
        val year = normalizeYear(yearText.toIntOrNull() ?: return null)
        if (year !in 1900..2200) return null
        // Двузначный год модель часто путает (29.12.15 вместо 2026).
        if (yearText.length <= 2 && year < today.year - 1) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseTextDate(match: MatchResult, today: LocalDate): LocalDate? {
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = monthNumber(match.groupValues[2]) ?: return null
        val yearText = match.groupValues[3]
        if (yearText.isBlank()) return resolveYear(day, month, today)
        val year = yearText.toIntOrNull() ?: return null
        if (year !in 1900..2200) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun resolveYear(day: Int, month: Int, today: LocalDate): LocalDate? {
        if (month !in 1..12) return null
        val candidate = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
        if (candidate != null && candidate >= today) return candidate
        return runCatching { LocalDate.of(today.year + 1, month, day) }.getOrNull()
    }

    private fun relativeDate(word: String, today: LocalDate): LocalDate =
        when (word.lowercase()) {
            "послезавтра" -> today.plusDays(2)
            "завтра" -> today.plusDays(1)
            else -> today
        }

    private fun monthNumber(stem: String): Int? {
        val value = stem.lowercase().replace('ё', 'е')
        return when {
            value.startsWith("январ") -> 1
            value.startsWith("феврал") -> 2
            value.startsWith("март") -> 3
            value.startsWith("апрел") -> 4
            value.startsWith("ма") -> 5
            value.startsWith("июн") -> 6
            value.startsWith("июл") -> 7
            value.startsWith("август") -> 8
            value.startsWith("сентябр") -> 9
            value.startsWith("октябр") -> 10
            value.startsWith("ноябр") -> 11
            value.startsWith("декабр") -> 12
            else -> null
        }
    }

    private fun extractTimeFromOcr(ocrText: String): LocalTime? {
        val lines = ocrText.lines().map { clean(it) }.filter { it.isNotEmpty() }

        // 1. Подписанные время/начало/дата назначения.
        for (line in lines) {
            val match = TIME_LABEL.matchEntire(line) ?: continue
            extractTime(match.groupValues[2])?.let { return it }
        }

        // На билете цена 15.15 может идти раньше даты концерта. Сначала ищем явное HH:MM.
        for (line in lines) {
            if (containsDate(line)) findTime(TIME, line)?.let { return it }
        }
        // 2. Время в одной строке с датой: «Дата назначения 14.12.2026 09.20».
        for (line in lines) {
            if (!containsDate(line)) continue
            extractTime(line)?.let { return it }
        }

        // 3. Время с предлогом: «в 15:00», «к 15:00».
        for (line in lines) {
            val match = TIME_WITH_PREPOSITION.find(line) ?: continue
            timeFromGroups(match.groupValues[1], match.groupValues[2])?.let { return it }
        }

        return extractTime(ocrText)
    }

    private fun containsDate(text: String): Boolean =
        ISO_DATE.containsMatchIn(text) ||
            NUMERIC_DATE.containsMatchIn(text) ||
            TEXT_DATE.containsMatchIn(text) ||
            RELATIVE_DATE.containsMatchIn(text)

    private fun extractTime(text: String): LocalTime? {
        findTime(TIME, text)?.let { return it }
        // Время через точку («09.20») встречается в медицинских выписках.
        // Перед поиском убираем даты, чтобы не принять «14.12» за время.
        var withoutDates = ISO_DATE.replace(text) { match ->
            if (isValidIsoDate(match)) " " else match.value
        }
        withoutDates = NUMERIC_DATE.replace(withoutDates) { match ->
            if (isValidNumericDate(match)) " " else match.value
        }
        withoutDates = TEXT_DATE.replace(withoutDates) { match ->
            if (isValidTextDate(match)) " " else match.value
        }
        findTime(DOT_TIME, withoutDates)?.let { return it }
        return EventHeuristics.extractBareHour(withoutDates)
    }

    private fun findTime(regex: Regex, text: String): LocalTime? {
        for (match in regex.findAll(text)) {
            timeFromGroups(match.groupValues[1], match.groupValues[2])?.let { return it }
        }
        return null
    }

    private fun timeFromGroups(hourText: String, minuteText: String): LocalTime? {
        val hour = hourText.toIntOrNull() ?: return null
        val minute = minuteText.toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    private fun findDoctor(ocrText: String): String? {
        for (line in ocrText.lines()) {
            val match = DOCTOR.find(line) ?: continue
            val surname = match.groupValues[1]
            val first = match.groupValues[2]
            val second = match.groupValues[3]
            return "$surname $first.$second."
        }
        // Запасной вариант: отдельная строка «Маслянко М.А.» без слова «врач».
        for (line in ocrText.lines()) {
            val cleaned = clean(line)
            if (cleaned.isEmpty() || cleaned.any { it.isDigit() }) continue
            if (cleaned.split(' ').size > 6) continue
            val match = DOCTOR_NAME.find(cleaned) ?: continue
            val surname = match.groupValues[1]
            val first = match.groupValues[2]
            val second = match.groupValues[3]
            return "$surname $first.$second."
        }
        return null
    }

    private fun extractPlace(ocrText: String): PlaceDetails? {
        val lines = ocrText.lines().map { clean(it) }.filter { it.isNotEmpty() }
        val value = lines.firstNotNullOfOrNull { line ->
            PLACE_ROW.matchEntire(line)?.groupValues?.get(1)?.trim()?.takeIf { candidate ->
                candidate.isNotBlank() && !candidate.equals("кабинет", ignoreCase = true)
            }
        } ?: return null
        val facility = FACILITY.find(value)?.groupValues?.get(1)?.trim()
            ?.replaceFirstChar { it.titlecase() }
        val addressMatch = ADDRESS.find(value)
        val address: String?
        val streetName: String?
        if (addressMatch != null) {
            val prefix = addressMatch.groupValues[1]
            val name = addressMatch.groupValues[2]
            val number = addressMatch.groupValues[3]
            val fraction = addressMatch.groupValues[4].takeIf { it.isNotBlank() }
            val house = if (fraction != null) "$number/$fraction" else number
            address = "$prefix $name $house"
            streetName = name
        } else {
            address = null
            streetName = null
        }
        if (facility == null && address == null) return null
        return PlaceDetails(facility, address, streetName)
    }

    private fun fallbackEvent(
        ocrText: String,
        list: ChecklistExtractor.TextList,
    ): FallbackEvent {
        val rawLines = ocrText.lines()
        val lines = rawLines.map { clean(it) }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            val title = if (list.items.isNotEmpty()) "Список дел" else "Событие с фотографии"
            return FallbackEvent(title, "")
        }

        val serviceIndex = lines.indexOfFirst { SERVICE_ROW.matchEntire(it) != null }
        val service = if (serviceIndex >= 0) {
            SERVICE_ROW.matchEntire(lines[serviceIndex])?.groupValues?.get(1)?.trim()
                ?.takeIf { it.length > 2 }
        } else {
            null
        }

        if (service != null) {
            val rest = lines.drop(serviceIndex + 1).mapNotNull { line ->
                contentLine(line) ?: return@mapNotNull null
            }
            return FallbackEvent(service.take(100), conciseDetails(rest, ocrText))
        }

        val content = ArrayList<String>()
        for ((index, raw) in rawLines.withIndex()) {
            val line = clean(raw)
            if (line.isEmpty()) continue
            if (index in list.consumedLines) {
                if (content.isEmpty()) {
                    list.headByLine[index]?.let { head ->
                        contentLine(head)?.let { content += it }
                    }
                }
                continue
            }
            contentLine(line)?.let { content += it }
        }
        if (content.isEmpty()) {
            val title = if (list.items.isNotEmpty()) "Список дел" else "Событие с фотографии"
            return FallbackEvent(title, "")
        }
        if (content.size == 1) {
            val only = content[0]
            val cabinet = cabinetNumber(only)
            if (cabinet != null) {
                val remainder = cabinetRemainder(only)
                return FallbackEvent("Кабинет $cabinet", remainder)
            }
        }
        val title = content.first()
        return FallbackEvent(title.take(100), conciseDetails(content.drop(1), ocrText))
    }

    private fun conciseDetails(lines: List<String>, source: String): String {
        if (lines.size > 2) return ""
        val details = lines.joinToString(" ")
        return if (EventValidation.isDump(details, source)) "" else details
    }

    private fun cabinetNumber(line: String): String? {
        val match = CABINET_NUMBER.find(line) ?: return null
        return match.groupValues[1].ifBlank { match.groupValues[2] }.takeIf { it.isNotBlank() }
    }

    private fun cabinetRemainder(line: String): String {
        val match = CABINET_NUMBER.find(line) ?: return ""
        return line.removeRange(match.range)
            .trim(' ', ',', ';', '/', '-', '–', '—')
            .take(300)
    }

    private fun contentLine(line: String): String? {
        if (EventValidation.isHeading(line)) return null
        if (NOISE.containsMatchIn(line)) return null
        val stripped = stripFieldLabel(line)
        if (stripped.length < 2) return null
        if (ONLY_LABEL.matches(stripped)) return null
        if (EventHeuristics.isOnlyWhen(stripped)) return null
        val text = EventHeuristics.stripWhenFragments(stripped).trim(' ', ':', ';', ',')
        if (text.length < 2) return null
        if (ONLY_LABEL.matches(text)) return null
        return text
    }

    private fun stripFieldLabel(line: String): String {
        val match = FIELD_LABEL.find(line) ?: return clean(line)
        return clean(line.removeRange(match.range))
    }

    private fun isValidIsoDate(match: MatchResult): Boolean {
        val year = match.groupValues[1].toIntOrNull() ?: return false
        val month = match.groupValues[2].toIntOrNull() ?: return false
        val day = match.groupValues[3].toIntOrNull() ?: return false
        return year in 1900..2200 && runCatching { LocalDate.of(year, month, day) }.isSuccess
    }

    private fun isValidNumericDate(match: MatchResult): Boolean {
        val day = match.groupValues[1].toIntOrNull() ?: return false
        val month = match.groupValues[2].toIntOrNull() ?: return false
        val yearText = match.groupValues[3]
        val year = if (yearText.isBlank()) 2000 else normalizeYear(yearText.toIntOrNull() ?: return false)
        return year in 1900..2200 && runCatching { LocalDate.of(year, month, day) }.isSuccess
    }

    private fun isValidTextDate(match: MatchResult): Boolean {
        val day = match.groupValues[1].toIntOrNull() ?: return false
        val month = monthNumber(match.groupValues[2]) ?: return false
        val yearText = match.groupValues[3]
        val year = if (yearText.isBlank()) 2000 else yearText.toIntOrNull() ?: return false
        return year in 1900..2200 && runCatching { LocalDate.of(year, month, day) }.isSuccess
    }

    private fun isValidTime(match: MatchResult): Boolean {
        val hour = match.groupValues[1].toIntOrNull() ?: return false
        val minute = match.groupValues[2].toIntOrNull() ?: return false
        return hour in 0..23 && minute in 0..59
    }

    private fun buildTitle(
        modelTitle: String,
        fallback: FallbackEvent,
        ocrText: String,
    ): String {
        val cleaned = cleanModelValue(modelTitle)
        var title = EventHeuristics.stripWhenFragments(clean(cleaned))
            .trim('"', '«', '»', '\'', '.', ' ')
        if (title.isBlank() || !isGrounded(title, ocrText)) {
            title = fallback.title
        }
        return normalizeTitle(title)
    }

    private fun normalizeTitle(raw: String): String {
        var title = clean(raw).trim('"', '«', '»', '\'', '.', ' ')
        if (title.isBlank()) title = "Событие с фотографии"
        title = LEADING_RECEIPT.replace(title, "Приём")
        title = LEADING_DOCTOR.replace(title, "Приём у врача")
        if (title.contains("осмотр", ignoreCase = true) ||
            title.contains("консультац", ignoreCase = true) ||
            title.contains("повторн", ignoreCase = true) ||
            title.contains('(')
        ) {
            SERVICE_DOCTOR.find(title)?.let { match ->
                title = "Приём у врача-${match.groupValues[1]}"
            }
        }
        title = WHITESPACE.replace(title, " ").trim()
        if (title.isNotEmpty()) {
            title = title.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        return title.take(100)
    }

    private fun buildDescription(
        modelDescription: String,
        fallback: FallbackEvent,
        doctor: String?,
        place: PlaceDetails?,
        ocrText: String,
    ): String {
        val canonical = canonicalDescription(place, doctor)
        var description = clean(modelDescription).trim('"', '«', '»', ' ')
        val grounded = description.isNotBlank() && !EventValidation.isDump(description, ocrText) &&
            isGrounded(description, ocrText)
        // Если модель скопировала из OCR много мусора (дата, служебные подписи),
        // заменяем описание на аккуратную строку «место, врач».
        val noisyModelDescription = description.length > canonical.length + 60 ||
            DATE_NOISE.containsMatchIn(description)
        if (canonical.isNotBlank() && (!grounded || noisyModelDescription)) {
            description = canonical
        } else if (!grounded) {
            description = fallback.description
        }
        description = clean(description)
        description = description.replace(
            Regex("(?iu)^кабинет\\s+(?=[А-ЯЁ][а-яё-]+\\s+[Оо]тделение)"),
            "",
        )
        if (place != null) {
            val placeText = place.text
            if (!placeText.isNullOrBlank()) {
                val hasFacility = description.contains("отделени", ignoreCase = true)
                val hasStreet = place.streetName?.let { street ->
                    description.contains(street, ignoreCase = true)
                } ?: false
                if (description.isBlank()) {
                    description = placeText
                } else if (!hasFacility) {
                    description = "$placeText. $description"
                } else {
                    val address = place.address
                    if (address != null && !description.contains(address, ignoreCase = true)) {
                        val addressMatch = ADDRESS.find(description)
                        if (addressMatch != null) {
                            description = description.replaceRange(addressMatch.range, address)
                        } else if (!hasStreet) {
                            description = description.trimEnd('.', ';', ' ') + ", $address"
                        }
                    }
                }
            }
        }
        if (doctor != null) {
            val surname = doctor.substringBefore(' ')
            val nameRegex = Regex(
                Regex.escape(surname) + "\\s*[А-ЯЁ]\\.?\\s*[А-ЯЁ]\\.?",
            )
            if (description.isBlank()) {
                description = "Врач: $doctor"
            } else if (nameRegex.containsMatchIn(description)) {
                description = nameRegex.replace(description) { doctor }
                if (!Regex("(?iu)врач").containsMatchIn(description)) {
                    val ending = Regex("\\s*" + Regex.escape(doctor) + "\\.?\\s*$")
                    description = if (ending.containsMatchIn(description)) {
                        ending.replace(description, ", врач $doctor")
                    } else {
                        "${description.trimEnd('.')}. Врач: $doctor"
                    }
                }
            } else if (!Regex("(?iu)" + Regex.escape(surname)).containsMatchIn(description)) {
                description = description.trimEnd('.', ';', ' ') + ", врач $doctor"
            }
        }
        description = clean(description)
        if (description.isNotBlank() && !description.endsWith(".")) {
            description += "."
        }
        return description.trim()
    }

    private fun canonicalDescription(place: PlaceDetails?, doctor: String?): String {
        val location = when {
            place == null -> null
            place.facility != null && place.address != null -> "${place.facility} (${place.address})"
            else -> place.text
        }
        return buildString {
            if (!location.isNullOrBlank()) append(location)
            if (doctor != null) {
                if (isNotEmpty()) append(", врач $doctor") else append("Врач: $doctor")
            }
        }.trim()
    }

    private fun isGrounded(text: String, ocrText: String): Boolean {
        val cleaned = clean(text).trim('"', '«', '»', '.', ',', ';', ':', '!', '?')
        if (cleaned.isBlank()) return false
        val tokens = MATCH_TOKEN.findAll(cleaned.lowercase().replace('ё', 'е'))
            .map { it.value }
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toList()
        if (tokens.isEmpty()) return false
        val ocr = ocrText.lowercase().replace('ё', 'е')
        return tokens.all { token ->
            ocr.contains(token) || (token.length > 5 && ocr.contains(token.take(5)))
        }
    }

    private fun normalizeYear(year: Int): Int = if (year < 100) year + 2000 else year

    private fun clean(text: String): String = WHITESPACE.replace(text, " ").trim()
}
