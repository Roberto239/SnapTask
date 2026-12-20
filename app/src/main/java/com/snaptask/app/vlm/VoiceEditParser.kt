package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import java.time.LocalDate
import java.time.LocalTime

/**
 * Офлайн-разбор голосовых команд редактирования уже заполненной задачи:
 * «перенеси на завтра в 10», «напомни в 18:00», «повторяй по будням»,
 * «напомни за час до», «переименуй в …», «добавь в описание …»,
 * «измени описание на …», «очисти описание».
 *
 * Парсер работает по нормализованному [SpokenTextNormalizer] тексту и не
 * зависит от Android. Если фраза не похожа на команду, возвращает null —
 * тогда работает обычный конвейер извлечения события.
 */
data class VoiceEditCommand(
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val recurrence: RecurrenceUnit? = null,
    val clearRecurrence: Boolean = false,
    val addOffsetMinutes: Int? = null,
    val removeOffsetMinutes: Int? = null,
    val clearOffsets: Boolean = false,
    val title: String? = null,
    /** Полная замена описания («измени описание на …»). */
    val description: String? = null,
    /** Дописать текст в описание («добавь в описание …»). */
    val appendDescription: String? = null,
    /** Очистить описание («очисти описание»). */
    val clearDescription: Boolean = false,
) {
    val hasChanges: Boolean
        get() = date != null || time != null || recurrence != null || clearRecurrence ||
            addOffsetMinutes != null || removeOffsetMinutes != null || clearOffsets ||
            !title.isNullOrBlank() || hasDescriptionChanges

    val hasDescriptionChanges: Boolean
        get() = description != null || !appendDescription.isNullOrBlank() || clearDescription
}

object VoiceEditParser {

    private const val DESCRIPTION_NOUN =
        "(?:описани[а-яё]*|заметк[а-яё]*|заметок|комментари[а-яё]*|примечани[а-яё]*)"
    private const val DESCRIPTION_TAIL = "\\s*[.!?…]*\\s*$"

    private val RENAME = Regex(
        "(?iu)^\\s*(?:переименуй|переименовать|назови|измени\\s+название|поменяй\\s+название)" +
            "(?:\\s+(?:задачу|её|ее))?(?:\\s+(?:в|на))?\\s+(.+?)\\s*[.!?]?\\s*$",
    )
    private val CLEAR_DESCRIPTION = Regex(
        "(?iu)^\\s*(?:очисти|очистить|удали|удалить|убери|убрать|сотри|стереть|сбрось|сбросить)" +
            "(?:\\s+(?:пожалуйста|мне))?\\s+(?:вс[её]\\s+|все\\s+|полностью\\s+)?$DESCRIPTION_NOUN" +
            "(?:\\s+(?:полностью|целиком|вообще))?$DESCRIPTION_TAIL",
    )
    private val SET_DESCRIPTION = Regex(
        "(?iu)^\\s*(?:измени|изменить|поменяй|поменять|замени|заменить|перепиши|переписать|" +
            "установи|установить|обнови|обновить)(?:\\s+(?:пожалуйста|мне))?\\s+$DESCRIPTION_NOUN" +
            "(?:(?:\\s+(?:(?:на|как)\\s+)?)|(?:\\s*[:—–-]\\s*))(.+?)$DESCRIPTION_TAIL",
    )
    private val APPEND_DESCRIPTION_AFTER_VERB = Regex(
        "(?iu)^\\s*(?:добавь|добавить|допиши|дописать|запиши|записать|внеси|внести|впиши|вписать|" +
            "припиши|приписать|дополни|дополнить|сохрани|сохранить|напиши|написать|укажи|указать)" +
            "(?:\\s+(?:пожалуйста|мне))?\\s+(?:в|во)\\s+(?:мо[её]\\s+|новое\\s+)?$DESCRIPTION_NOUN" +
            "\\s*(?:[:—–-]\\s*)?(.+?)$DESCRIPTION_TAIL",
    )
    private val APPEND_DESCRIPTION_BEFORE_NOUN = Regex(
        "(?iu)^\\s*(?:добавь|добавить|допиши|дописать|запиши|записать|внеси|внести|впиши|вписать|" +
            "припиши|приписать)(?:\\s+(?:пожалуйста|мне))?\\s+(.+?)\\s+(?:в|во)\\s+(?:мо[её]\\s+|новое\\s+)?" +
            "$DESCRIPTION_NOUN$DESCRIPTION_TAIL",
    )
    private val APPEND_DESCRIPTION_NOUN_FIRST = Regex(
        "(?iu)^\\s*(?:в|во)\\s+(?:мо[её]\\s+|новое\\s+)?$DESCRIPTION_NOUN\\s+" +
            "(?:добавь|добавить|допиши|дописать|запиши|записать|внеси|внести|впиши|вписать|" +
            "припиши|приписать|напиши|написать|укажи|указать)(?:\\s+(?:пожалуйста|мне))?\\s+" +
            "(.+?)$DESCRIPTION_TAIL",
    )
    private val CLEAR_RECURRENCE = Regex(
        "(?iu)(?:(?:убери|удали|отмени|сними|выключи)\\s+(?:вс[её]\\s+)?повторени[а-яё]*|" +
            "без\\s+(?:вс[её]\\s+)?повторени[а-яё]*|без\\s+повтора|не\\s+повторяй|не\\s+повторять)",
    )
    private val CLEAR_OFFSETS = Regex(
        "(?iu)(?:(?:убери|удали|отмени|сними|очисти|выключи)\\s+(?:все\\s+)?" +
            "(?:дополнительн[а-яё]*\\s+)?напоминани[а-яё]*|" +
            "без\\s+(?:дополнительн[а-яё]*\\s+)?напоминани[а-яё]*)",
    )
    private val OFFSET_PHRASE = Regex(
        "(?iu)(?<![а-яё])за\\s+(?:(\\d{1,3}|один|одну|одна|два|две|три|четыре|пять|шесть|семь|восемь|" +
            "девять|десять|одиннадцать|двенадцать|пятнадцать|двадцать|тридцать|сорок|пару|пары)" +
            "\\s+)?(полчаса|минут[аыу]?|мин\\.?|час(?:а|ов)?|ч\\.?|день|дня|дней|сутки|суток|" +
            "неделю|недели|недель)(?![а-яё])",
    )
    private val REMOVE_VERB = Regex(
        "(?iu)(?:убери|убрать|удали|удалить|отмени|отменить|сними|снять|очисти|очистить|выключи|выключить)",
    )
    private val ADD_VERB = Regex(
        "(?iu)(?:напомни|напомнить|добавь|добавить|поставь|поставить|установи|установить|" +
            "включи|включить|сделай|сделать|нужно|надо)",
    )
    private val EDIT_VERB = Regex(
        "(?iu)(?:перенеси|перенести|передвинь|передвинуть|переставь|переставить|сдвинь|сдвинуть|" +
            "отложи|отложить|измени|изменить|поменяй|поменять|назначь|назначить|поставь|поставить|" +
            "установи|установить|напомни|напомнить|сделай|сделать|включи|включить|настрой|настроить|" +
            "повторяй|повторять|повтори|отметь|отметить|нужно|надо)",
    )
    private val COMMAND_FILLER = Regex(
        "(?iu)(?<![а-яё])(?:пожалуйста|напоминание|напоминания|напоминаний|задачу|задаче|задачи|" +
            "срок|время|дату|дата|мне|нужно|надо|ещё|еще|эту|это|на|в|во|к|с|до|по|и|а|же|" +
            "поставь|поставить|установи|установить|сделай|сделать|включи|включить|настрой|настроить|" +
            "измени|изменить|поменяй|поменять|назначь|назначить|повторяй|повторять|повтори|повтор|" +
            "повторение|напомни|напомнить|перенеси|перенести|передвинь|сдвинь|переставь|отложи|отложить|" +
            "убери|убрать|удали|удалить|отмени|отменить|сними|снять|очисти|очистить|выключи|выключить|" +
            "добавь|добавить|отметь|отметить)(?![а-яё])",
    )
    private val PUNCTUATION = Regex("[\\s,.;:!?—–\\-()]+")

    fun parse(
        text: String,
        today: LocalDate = LocalDate.now(),
    ): VoiceEditCommand? {
        val raw = text.trim()
        if (raw.isBlank()) return null

        RENAME.matchEntire(raw)?.let { match ->
            val title = match.groupValues[1]
                .trim()
                .trim('"', '«', '»', '\'', '.', '!', '?', ',')
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            if (title.isNotBlank()) return VoiceEditCommand(title = title)
        }

        if (CLEAR_DESCRIPTION.matchEntire(raw) != null) {
            return VoiceEditCommand(clearDescription = true)
        }
        SET_DESCRIPTION.matchEntire(raw)?.let { match ->
            val value = cleanDescription(match.groupValues[1])
            if (value.isNotBlank()) return VoiceEditCommand(description = value)
        }
        APPEND_DESCRIPTION_AFTER_VERB.matchEntire(raw)?.let { match ->
            val value = cleanDescription(match.groupValues[1])
            if (value.isNotBlank()) return VoiceEditCommand(appendDescription = value)
        }
        APPEND_DESCRIPTION_BEFORE_NOUN.matchEntire(raw)?.let { match ->
            val value = cleanDescription(match.groupValues[1])
            if (value.isNotBlank()) return VoiceEditCommand(appendDescription = value)
        }
        APPEND_DESCRIPTION_NOUN_FIRST.matchEntire(raw)?.let { match ->
            val value = cleanDescription(match.groupValues[1])
            if (value.isNotBlank()) return VoiceEditCommand(appendDescription = value)
        }

        var working = raw
        var clearRecurrence = false
        if (CLEAR_RECURRENCE.containsMatchIn(working)) {
            clearRecurrence = true
            working = CLEAR_RECURRENCE.replace(working, " ")
        }

        var addOffset: Int? = null
        var removeOffset: Int? = null
        var clearOffsets = false

        val offsetMatch = OFFSET_PHRASE.find(raw)
        if (offsetMatch != null) {
            val minutes = offsetMinutes(offsetMatch)
            if (minutes != null) {
                if (REMOVE_VERB.containsMatchIn(raw)) {
                    removeOffset = minutes
                } else if (ADD_VERB.containsMatchIn(raw)) {
                    addOffset = minutes
                }
            }
            if (addOffset != null || removeOffset != null) {
                working = OFFSET_PHRASE.replace(working, " ")
            }
        }
        // Если конкретное смещение не распознали, но просят убрать напоминания —
        // очищаем все дополнительные напоминания.
        if (addOffset == null && removeOffset == null && CLEAR_OFFSETS.containsMatchIn(working)) {
            clearOffsets = true
            working = CLEAR_OFFSETS.replace(working, " ")
        }

        val recurrence = EventHeuristics.detectRecurrence(working)
        var setRecurrence: RecurrenceUnit? = null
        var date: LocalDate? = null
        var time: LocalTime? = null

        val strippedWhen = EventHeuristics.stripWhenFragments(working)
        val leftover = COMMAND_FILLER.replace(strippedWhen, " ")
            .replace(PUNCTUATION, " ")
            .trim()
        val hasEditVerb = EDIT_VERB.containsMatchIn(raw)

        if (recurrence != RecurrenceUnit.NONE && (hasEditVerb || leftover.isBlank())) {
            setRecurrence = recurrence
        }

        val hasScheduleVerb = hasEditVerb || setRecurrence != null || addOffset != null ||
            removeOffset != null || clearOffsets || clearRecurrence
        if (hasScheduleVerb) {
            date = EventParser.extractDateValue(working, today)
            time = EventParser.extractTimeValue(working)
        }

        val command = VoiceEditCommand(
            date = date,
            time = time,
            recurrence = setRecurrence,
            clearRecurrence = clearRecurrence,
            addOffsetMinutes = addOffset,
            removeOffsetMinutes = removeOffset,
            clearOffsets = clearOffsets,
        )
        if (!command.hasChanges) return null

        // Команда без глагола-редактирования допустима только для чистого
        // повторения («по будням», «каждые 2 недели», «ежегодно»).
        if (!hasEditVerb && setRecurrence == null && !clearRecurrence &&
            addOffset == null && removeOffset == null && !clearOffsets
        ) {
            return null
        }
        return command
    }

    private fun cleanDescription(raw: String): String {
        val cleaned = raw.trim()
            .trim('"', '«', '»', '\'', ' ')
            .trimStart(':', '—', '–', '-', ',', '.', ' ')
            .replace(Regex("[\\s.!?…,;:]+$"), "")
            .trim()
        if (cleaned.isBlank()) return ""
        return cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun offsetMinutes(match: MatchResult): Int? {
        val unit = match.groupValues[2].lowercase()
        if (unit.startsWith("полчас")) return 30
        val count = match.groupValues[1]
            .lowercase()
            .takeIf { it.isNotBlank() }
            ?.let(::parseCount)
            ?: 1
        val minutes = when {
            unit.startsWith("мин") -> count
            unit.startsWith("ч") -> count * 60
            unit.startsWith("д") || unit.startsWith("сут") -> count * 24 * 60
            unit.startsWith("недел") -> count * 7 * 24 * 60
            else -> return null
        }
        return minutes.takeIf { it in 1..ReminderOffsets.MAX_OFFSET_MINUTES }
    }

    private fun parseCount(raw: String): Int? = raw.toIntOrNull() ?: when (raw) {
        "один", "одну", "одна" -> 1
        "два", "две", "пару", "пары" -> 2
        "три" -> 3
        "четыре" -> 4
        "пять" -> 5
        "шесть" -> 6
        "семь" -> 7
        "восемь" -> 8
        "девять" -> 9
        "десять" -> 10
        "одиннадцать" -> 11
        "двенадцать" -> 12
        "пятнадцать" -> 15
        "двадцать" -> 20
        "тридцать" -> 30
        "сорок" -> 40
        else -> null
    }
}
