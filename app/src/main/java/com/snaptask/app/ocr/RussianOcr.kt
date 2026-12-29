package com.snaptask.app.ocr

import java.time.LocalDate

/** Correct visually identical glyphs only in OCR output, never in the user's edits. */
internal object RussianOcr {
    private const val LATIN = "ABCEHKMOPTXaceopxy"
    private const val CYRILLIC = "АВСЕНКМОРТХасеорху"
    private val words = Regex("""(?<![\p{L}\d_@])[а-яА-ЯёЁA-Za-z]{3,}(?![\p{L}\d_@])""")
    private const val D = """[0-9OoОоЗзIІl]"""
    private val clock = Regex("""(?<![\p{L}\d:])($D{1,2})\s*[;:]\s*($D{2})(?![\p{L}\d:])""")
    private val date = Regex("""(?<![\p{L}\d./])($D{1,2})([./])($D{1,2})\2($D{4})(?![\p{L}\d])""")
    private val room = Regex("""(?iu)\b(каб(?:инет)?|ауд(?:итория)?|офис|зал)([.:№ ]+)($D{2,4})\b""")
    private val digits = Regex("""\d+""")
    private val suspect = Regex("""(?<!\d)\d{3}[./]\d\d[./](?:19|20)\d\d(?!\d)""")
    private val fullDate = Regex("""(?<!\d)(\d\d)[./](\d\d)[./]((?:19|20)\d\d)(?!\d)""")

    fun malformedDate(text: String) = suspect.containsMatchIn(text)

    fun confirmedDate(first: String, second: String): Boolean {
        val original = suspect.find(first)?.value ?: return false
        val candidate = fullDate.find(second) ?: return false
        val (day, month, year) = candidate.destructured
        return original.endsWith(candidate.value) &&
            runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.isSuccess
    }

    fun repair(value: String): String {
        if (value.none { it in LATIN || it in "ОоЗзIІl" }) return value
        val text = words.replace(value) { match ->
            val word = match.value
            if (word.count { it in 'А'..'я' || it in "Ёё" } < 2 ||
                word.any { it.code < 128 && it !in LATIN }
            ) word else buildString {
                for (ch in word) append(CYRILLIC.getOrNull(LATIN.indexOf(ch)) ?: ch)
            }
        }
        if (text.none(Char::isDigit)) return text
        val withDate = date.replace(text) { match ->
            val (day, sep, month, year) = match.destructured
            val y = number(year).toInt()
            if (match.value.count(Char::isDigit) < 4 || y !in 1900..2099 ||
                runCatching { LocalDate.of(y, number(month).toInt(), number(day).toInt()) }.isFailure
            ) match.value else number(day) + sep + number(month) + sep + y
        }
        val withTime = clock.replace(withDate) { match ->
            val hour = number(match.groupValues[1])
            val minute = number(match.groupValues[2])
            if (match.value.count(Char::isDigit) >= 2 && hour.toInt() <= 23 && minute.toInt() <= 59)
                "$hour:$minute" else match.value
        }
        return room.replace(withTime) { match ->
            val (label, space, raw) = match.destructured
            if (raw.count(Char::isDigit) >= 2 && raw.all { it.isDigit() || it in "OoОоЗз" }) {
                label + space + number(raw)
            } else match.value
        }
    }

    private fun number(raw: String) = buildString {
        for (c in raw) append(when (c) {
            'O', 'o', 'О', 'о' -> '0'
            'З', 'з' -> '3'
            'I', 'І', 'l' -> '1'
            else -> c
        })
    }

    /** Do not let a less complete reading discard a clear room number, date or time. */
    fun losesNumbers(printed: String, alternate: String): Boolean {
        val known = digits.findAll(repair(printed)).map { it.value }.filter { it.length >= 2 }.toList()
        if (known.isEmpty()) return false
        val other = digits.findAll(repair(alternate)).map { it.value }.toMutableList()
        return known.any { !other.remove(it) }
    }
}
