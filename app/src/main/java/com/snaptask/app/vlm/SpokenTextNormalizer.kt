package com.snaptask.app.vlm

/**
 * Приводит распознанную речь (GigaAM/Vosk) к виду, который понимают эвристики и Qwen:
 * числительные времени, дат и «через N» заменяются цифрами
 * («в девятнадцать ноль ноль» → «в 19:00», «пятого декабря» → «5 декабря»,
 * «через два дня» → «через 2 дня»). Остальной текст не меняется.
 */
internal object SpokenTextNormalizer {

    private data class Token(val text: String, val start: Int, val end: Int)

    private data class Replacement(val start: Int, val end: Int, val text: String)

    private data class ParsedNumber(val value: Int, val nextIndex: Int)

    private data class ParsedTime(
        val hour: Int,
        val minute: Int,
        val endIndex: Int,
        val strong: Boolean,
    )

    private val TOKEN = Regex("[\\p{L}\\p{N}]+")
    private val DIGITS = Regex("\\d+")
    // Уже готовая запись времени от распознавателя («19:00», «9.30», «19:00:00»):
    // её токены не трогаем, иначе «в 19:00» превращается в «в 19:00:00».
    private val EXISTING_CLOCK = Regex("\\d{1,2}[:.]\\d{2}(?:[:.]\\d{2})?")

    private val CARDINAL_UNITS = mapOf(
        "ноль" to 0, "нуль" to 0,
        "один" to 1, "одна" to 1, "одно" to 1,
        "два" to 2, "две" to 2,
        "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7,
        "восемь" to 8, "девять" to 9, "десять" to 10,
        "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13,
        "четырнадцать" to 14, "пятнадцать" to 15, "шестнадцать" to 16,
        "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19,
    )
    private val CARDINAL_TENS = mapOf(
        "двадцать" to 20, "тридцать" to 30, "сорок" to 40,
        "пятьдесят" to 50, "шестьдесят" to 60,
        "семьдесят" to 70, "восемьдесят" to 80, "девяносто" to 90,
    )
    private val ZERO_WORDS = setOf("ноль", "нуль")
    private val ORDINAL_GENITIVE = mapOf(
        "первого" to 1, "второго" to 2, "третьего" to 3,
        "четвертого" to 4, "четвёртого" to 4, "пятого" to 5, "шестого" to 6,
        "седьмого" to 7, "восьмого" to 8, "девятого" to 9, "десятого" to 10,
        "одиннадцатого" to 11, "двенадцатого" to 12, "тринадцатого" to 13,
        "четырнадцатого" to 14, "пятнадцатого" to 15, "шестнадцатого" to 16,
        "семнадцатого" to 17, "восемнадцатого" to 18, "девятнадцатого" to 19,
        "двадцатого" to 20, "тридцатого" to 30,
    )
    private val ORDINAL_NEUTER = mapOf(
        "первое" to 1, "второе" to 2, "третье" to 3,
        "четвертое" to 4, "четвёртое" to 4, "пятое" to 5, "шестое" to 6,
        "седьмое" to 7, "восьмое" to 8, "девятое" to 9, "десятое" to 10,
        "одиннадцатое" to 11, "двенадцатое" to 12, "тринадцатое" to 13,
        "четырнадцатое" to 14, "пятнадцатое" to 15, "шестнадцатое" to 16,
        "семнадцатое" to 17, "восемнадцатое" to 18, "девятнадцатое" to 19,
        "двадцатое" to 20, "тридцатое" to 30,
    )
    private val TENS_WORDS = setOf("двадцать", "тридцать")

    private val TIME_PREPOSITIONS = setOf("в", "во", "к", "до", "после", "около")
    private val HOUR_SUFFIXES = setOf("час", "часа", "часов")
    private val TIME_OF_DAY = setOf("утра", "дня", "вечера", "ночи")
    private val MINUTE_SUFFIXES = setOf("минут", "минуты", "минуту")
    private val NON_TIME_NEXT = setOf(
        "раз", "раза", "человек", "человека", "рублей", "рубля", "процентов", "штук",
        "дней", "дня", "день", "недель", "недели", "неделю", "месяцев", "месяца", "месяц",
        "лет", "года", "год", "этаж", "этажа", "кабинет", "кабинета", "групп", "группы",
        "курс", "класс", "минут", "минуты", "минуту",
    )
    private val THROUGH_UNITS = setOf(
        "день", "дня", "дней", "неделю", "недели", "недель", "месяц", "месяца", "месяцев",
    )

    fun normalize(text: String): String {
        if (text.isBlank()) return text
        var result = normalizeTimes(text)
        result = normalizeOrdinals(result)
        result = normalizeThrough(result)
        return result
    }

    private fun tokenize(text: String): List<Token> =
        TOKEN.findAll(text).map { Token(it.value, it.range.first, it.range.last + 1) }.toList()

    private fun isAdjacent(text: String, left: Token, right: Token): Boolean =
        text.substring(left.end, right.start).isBlank()

    private fun applyReplacements(text: String, replacements: List<Replacement>): String {
        if (replacements.isEmpty()) return text
        val builder = StringBuilder(text.length + 16)
        var cursor = 0
        for (replacement in replacements.sortedBy { it.start }) {
            if (replacement.start < cursor) continue
            builder.append(text, cursor, replacement.start)
            builder.append(replacement.text)
            cursor = replacement.end
        }
        builder.append(text, cursor, text.length)
        return builder.toString()
    }

    private fun normalizeTimes(text: String): String {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return text
        val clockTokens = existingClockTokenIndexes(text, tokens)
        val replacements = ArrayList<Replacement>()
        var index = 0
        while (index < tokens.size) {
            if (index in clockTokens) {
                index++
                continue
            }
            val lower = tokens[index].text.lowercase()
            if (lower in TIME_PREPOSITIONS) {
                val next = index + 1
                if (next < tokens.size && next !in clockTokens &&
                    isAdjacent(text, tokens[index], tokens[next])
                ) {
                    val parsed = parseTime(text, tokens, next)
                    if (parsed != null && !followedByNonTimeWord(text, tokens, parsed.endIndex)) {
                        replacements += Replacement(
                            start = tokens[index].start,
                            end = tokens[parsed.endIndex].end,
                            text = "${tokens[index].text} ${formatTime(parsed.hour, parsed.minute)}",
                        )
                        index = parsed.endIndex + 1
                        continue
                    }
                }
            } else {
                val parsed = parseTime(text, tokens, index)
                if (parsed != null && parsed.strong &&
                    !followedByNonTimeWord(text, tokens, parsed.endIndex) &&
                    !isDurationPhrase(tokens, index, parsed.endIndex)
                ) {
                    replacements += Replacement(
                        start = tokens[index].start,
                        end = tokens[parsed.endIndex].end,
                        text = formatTime(parsed.hour, parsed.minute),
                    )
                    index = parsed.endIndex + 1
                    continue
                }
            }
            index++
        }
        return applyReplacements(text, replacements)
    }

    /**
     * «за два часа до», «через два часа», «два часа назад» — длительность, а не время суток.
     * Без этой проверки команда «напомни за 2 часа до» превращалась бы в «за 02:00 до».
     */
    private fun isDurationPhrase(tokens: List<Token>, start: Int, endIndex: Int): Boolean {
        val hasHourSuffix = (start..endIndex).any { tokens[it].text.lowercase() in HOUR_SUFFIXES }
        if (!hasHourSuffix) return false
        val previous = tokens.getOrNull(start - 1)?.text?.lowercase()
        val next = tokens.getOrNull(endIndex + 1)?.text?.lowercase()
        return previous == "за" || previous == "через" || next == "до" || next == "назад"
    }

    private fun followedByNonTimeWord(text: String, tokens: List<Token>, endIndex: Int): Boolean {
        val next = endIndex + 1
        if (next >= tokens.size) return false
        if (!isAdjacent(text, tokens[endIndex], tokens[next])) return false
        return tokens[next].text.lowercase() in NON_TIME_NEXT
    }

    private fun parseTime(text: String, tokens: List<Token>, start: Int): ParsedTime? {
        if (start >= tokens.size) return null
        val hourParsed = parseCardinal(text, tokens, start, maxValue = 23) ?: return null
        var index = hourParsed.nextIndex
        var strong = false

        if (index < tokens.size && isAdjacent(text, tokens[index - 1], tokens[index])) {
            val lower = tokens[index].text.lowercase()
            if (lower in HOUR_SUFFIXES) {
                strong = true
                index++
            } else if (lower in NON_TIME_NEXT) {
                return null
            }
        }

        var minute: Int? = null
        if (index < tokens.size && isAdjacent(text, tokens[index - 1], tokens[index])) {
            val lower = tokens[index].text.lowercase()
            if (lower in ZERO_WORDS) {
                val next = index + 1
                if (next < tokens.size && isAdjacent(text, tokens[index], tokens[next])) {
                    val digit = parseSingleDigit(tokens[next])
                    if (digit != null) {
                        minute = digit
                        index = next + 1
                    } else {
                        minute = 0
                        index += 1
                    }
                } else {
                    minute = 0
                    index += 1
                }
                strong = true
            } else {
                val minutesParsed = parseCardinal(text, tokens, index, maxValue = 59)
                if (minutesParsed != null && minutesParsed.value in 1..59) {
                    minute = minutesParsed.value
                    index = minutesParsed.nextIndex
                    strong = true
                } else if (lower in NON_TIME_NEXT && lower !in TIME_OF_DAY) {
                    // «дня» после «часа» — время суток («в два часа дня» → 14:00),
                    // а не длительность; без «часа» оно по-прежнему отсекается выше.
                    return null
                }
            }
        }

        var timeOfDay: String? = null
        if (index < tokens.size && isAdjacent(text, tokens[index - 1], tokens[index])) {
            val lower = tokens[index].text.lowercase()
            if (lower in TIME_OF_DAY) {
                timeOfDay = lower
                strong = true
                index++
            } else if (lower in MINUTE_SUFFIXES && minute != null) {
                index++
            }
        }

        var hour = hourParsed.value
        when (timeOfDay) {
            "вечера" -> if (hour in 1..11) hour += 12
            "дня" -> if (hour in 1..5) hour += 12
            "ночи" -> if (hour == 12) hour = 0
        }
        if (hour !in 0..23) return null
        val finalMinute = minute ?: 0
        if (finalMinute !in 0..59) return null
        return ParsedTime(
            hour = hour,
            minute = finalMinute,
            endIndex = index - 1,
            strong = strong,
        )
    }

    private fun existingClockTokenIndexes(text: String, tokens: List<Token>): Set<Int> {
        val spans = EXISTING_CLOCK.findAll(text).map { it.range }.toList()
        if (spans.isEmpty()) return emptySet()
        val result = HashSet<Int>()
        for ((index, token) in tokens.withIndex()) {
            if (spans.any { token.start <= it.last && it.first < token.end }) result += index
        }
        return result
    }

    private fun parseSingleDigit(token: Token): Int? {
        val word = token.text.lowercase()
        if (word.length == 1 && word[0] in '0'..'9') return word.toInt()
        val value = CARDINAL_UNITS[word] ?: return null
        return if (value in 0..9) value else null
    }

    private fun parseCardinal(
        text: String,
        tokens: List<Token>,
        start: Int,
        maxValue: Int,
    ): ParsedNumber? {
        if (start >= tokens.size) return null
        val token = tokens[start]
        val lower = token.text.lowercase()
        if (DIGITS.matches(lower)) {
            val value = lower.toIntOrNull() ?: return null
            return if (value in 0..maxValue) ParsedNumber(value, start + 1) else null
        }
        val tens = CARDINAL_TENS[lower]
        if (tens != null) {
            var value = tens
            var next = start + 1
            if (next < tokens.size && isAdjacent(text, token, tokens[next])) {
                val unit = CARDINAL_UNITS[tokens[next].text.lowercase()]
                if (unit != null && unit in 1..9) {
                    value += unit
                    next++
                }
            }
            return if (value in 0..maxValue) ParsedNumber(value, next) else null
        }
        val unit = CARDINAL_UNITS[lower] ?: return null
        return if (unit <= maxValue) ParsedNumber(unit, start + 1) else null
    }

    private fun formatTime(hour: Int, minute: Int): String =
        "%02d:%02d".format(hour, minute)

    private fun normalizeOrdinals(text: String): String {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return text
        val replacements = ArrayList<Replacement>()
        var index = 0
        while (index < tokens.size) {
            val lower = tokens[index].text.lowercase()
            val direct = ORDINAL_GENITIVE[lower] ?: ORDINAL_NEUTER[lower]
            if (direct != null) {
                replacements += Replacement(
                    start = tokens[index].start,
                    end = tokens[index].end,
                    text = direct.toString(),
                )
                index++
                continue
            }
            if (lower in TENS_WORDS && index + 1 < tokens.size) {
                val nextToken = tokens[index + 1]
                if (isAdjacent(text, tokens[index], nextToken)) {
                    val nextLower = nextToken.text.lowercase()
                    val unit = (ORDINAL_GENITIVE[nextLower] ?: ORDINAL_NEUTER[nextLower])
                        ?.takeIf { it in 1..9 }
                    if (unit != null) {
                        val tens = if (lower == "двадцать") 20 else 30
                        replacements += Replacement(
                            start = tokens[index].start,
                            end = nextToken.end,
                            text = (tens + unit).toString(),
                        )
                        index += 2
                        continue
                    }
                }
            }
            index++
        }
        return applyReplacements(text, replacements)
    }

    private fun normalizeThrough(text: String): String {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return text
        val replacements = ArrayList<Replacement>()
        for (index in tokens.indices) {
            val lower = tokens[index].text.lowercase()
            if (lower != "через") continue
            val numberStart = index + 1
            if (numberStart >= tokens.size || !isAdjacent(text, tokens[index], tokens[numberStart])) {
                continue
            }
            val parsed = parseCardinal(text, tokens, numberStart, maxValue = 365) ?: continue
            val unitIndex = parsed.nextIndex
            if (unitIndex >= tokens.size) continue
            if (!isAdjacent(text, tokens[unitIndex - 1], tokens[unitIndex])) continue
            if (tokens[unitIndex].text.lowercase() !in THROUGH_UNITS) continue
            replacements += Replacement(
                start = tokens[numberStart].start,
                end = tokens[unitIndex - 1].end,
                text = parsed.value.toString(),
            )
        }
        return applyReplacements(text, replacements)
    }
}
