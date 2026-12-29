package com.snaptask.app.ocr

/**
 * Чистая текстовая постобработка для рукописного OCR (PARSeq-S)
 * и общие эвристики «осмысленности» строки.
 */
object HandwritingText {

    private val WHITESPACE = Regex("\\s+")
    private val DIGIT_GAP_BEFORE_CABINET = Regex(
        "(?iu)(?<=\\d)[.\\s]+(?=\\d+\\s*(?:кабинет|каб\\b|офис|аудитори|этаж))",
    )
    private val ETAT = Regex("(?iu)\\bэта[тк]\\b")
    private val ETAZH_WRONG = Regex("(?iu)\\bетаж\\b")
    private val CABINET_FLOOR = Regex(
        "(?iu)(кабинет)\\s*[\\(|/]\\s*(\\d{1,2})\\s*этаж\\b",
    )
    private val CABINET_AFTER_DIGIT = Regex("(?iu)(?<=\\d)\\s+Кабинет\\b")
    private val COMMA_SPACES = Regex("\\s*,\\s*")
    private val MONTH_STEM = "(?:январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)[а-я]*"

    // PARSeq иногда теряет двоеточие: «29 декабря 1500» -> «29 декабря 15:00».
    private val COMPACT_TIME_AFTER_MONTH = Regex(
        "(?iu)(\\d{1,2}\\s+$MONTH_STEM\\s+(?:в\\s+|к\\s+|на\\s+)?)(\\d{1,2})(\\d{2})(?!\\d)",
    )
    private val COMPACT_TIME_AFTER_DATE = Regex(
        "(?iu)(\\d{1,2}[./]\\d{1,2}(?:[./]\\d{2,4})?\\s+(?:в\\s+|к\\s+|на\\s+)?)(\\d{1,2})(\\d{2})(?!\\d)",
    )

    private val DATE_OR_TIME = Regex(
        "(?<!\\d)\\d{1,2}:\\d{2}(?!\\d)|" +
            "(?<!\\d)\\d{1,2}[./]\\d{1,2}(?:[./]\\d{2,4})?(?!\\d)",
    )
    private val CYR_WORD = Regex("[А-Яа-яЁё]{2,}")
    private val LATIN_WORD = Regex("[A-Za-z]{2,}")
    private val SINGLE_NUMBER = Regex("^\\d{1,4}$")
    private val VOWELS = "аеёиоуыэюяaeiouy".toSet()
    private val CONSONANTS = "бвгджзйклмнпрстфхцчшщbcdfghjklmnpqrstvwxz".toSet()
    private val JUNK_WORDS = setOf("тие", "тіе", "де", "пн")

    fun normalizeLine(raw: String): String {
        var text = WHITESPACE.replace(raw.trim(), " ")
        text = COMPACT_TIME_AFTER_MONTH.replace(text, ::expandCompactTime)
        text = COMPACT_TIME_AFTER_DATE.replace(text, ::expandCompactTime)
        text = ETAZH_WRONG.replace(text, "этаж")
        text = ETAT.replace(text, "этаж")
        text = DIGIT_GAP_BEFORE_CABINET.replace(text, "")
        text = CABINET_FLOOR.replace(text) { match ->
            " ${match.groupValues[1].lowercase()}, ${match.groupValues[2]} этаж"
        }
        text = CABINET_AFTER_DIGIT.replace(text, " кабинет")
        text = COMMA_SPACES.replace(text, ", ")
        return text.trim(' ', ',', ';', '/')
    }

    private fun expandCompactTime(match: MatchResult): String {
        val prefix = match.groupValues[1].trimEnd()
        val digits = match.groupValues[2] + match.groupValues[3]
        // A four-digit year after a date is not a time unless there is an explicit preposition.
        if (digits.toIntOrNull() in 1900..2099 && prefix.substringAfterLast(' ').lowercase() !in setOf("в", "к", "на")) {
            return match.value
        }
        val hour = match.groupValues[2].toIntOrNull() ?: return match.value
        val minute = match.groupValues[3].toIntOrNull() ?: return match.value
        if (hour !in 0..23 || minute !in 0..59) return match.value
        return "${match.groupValues[1]}${match.groupValues[2]}:${match.groupValues[3]}"
    }

    fun isPlausibleText(rawLine: String): Boolean {
        val text = normalizeLine(rawLine)
        if (text.isBlank()) return false
        if (DATE_OR_TIME.containsMatchIn(text)) return true
        if (CYR_WORD.findAll(text).any { isMeaningfulWord(it.value) }) return true
        if (LATIN_WORD.findAll(text).any { isMeaningfulWord(it.value) }) return true
        val compact = text.trim(' ', '.', ',', ';', ':', '-', '–', '—', '/')
        return SINGLE_NUMBER.matches(compact)
    }

    private fun isMeaningfulWord(word: String): Boolean {
        val lower = word.lowercase()
        if (lower in JUNK_WORDS) return false
        if (lower.length < 3) return false
        var hasVowel = false
        var hasConsonant = false
        for (char in lower) {
            if (char in VOWELS) hasVowel = true
            else if (char in CONSONANTS) hasConsonant = true
        }
        return hasVowel && hasConsonant
    }
}
