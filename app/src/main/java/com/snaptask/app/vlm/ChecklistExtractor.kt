package com.snaptask.app.vlm

/**
 * Извлекает чек-лист только при реальной структуре списка: пункты с маркерами,
 * перечисление после двоеточия через запятую/точку с запятой или заголовок
 * «Купить продукты:» с пунктами на следующих строках. Упоминание «Взять чек-лист»
 * само по себе списком не считается.
 */
internal object ChecklistExtractor {

    data class TextList(
        val items: List<String> = emptyList(),
        val consumedLines: Set<Int> = emptySet(),
        val headByLine: Map<Int, String> = emptyMap(),
    )

    private val WHITESPACE = Regex("\\s+")
    private val WORD = Regex("[\\p{L}\\p{N}]+")
    private val PLACEHOLDER = Regex(
        "(?iu)^\\s*(нет|пусто|ничего|none|null|-–—)\\s*$",
    )
    private val BULLET = Regex("""^\s*(?:(?:[-–—•*·▪◦]|\d{1,2}[.)])\s+|(?:\[[ xX]?]|[☐□])\s*)(.+)$""")
    private val BULLET_PREFIX = Regex("""^(?:[-–—•*·▪◦☐□]|\d{1,2}[.)]|\[[ xX]?])\s*""")
    private val INLINE = Regex("^(.{2,70}?)\\s*:\\s*(\\S.*)$")
    private val HEADER = Regex("^(.{2,70}?)\\s*:\\s*$")
    private val NOISE = Regex(
        "(?iu)(записать пациента|запись завершена|записан на услугу|уведомление|" +
            "регистратура|талон на прием|распечат|печать:|пациент прошел|амбулаторн|" +
            "https?://|www\\.|\\.ru/|\\.com/)",
    )
    private val NON_LIST_LABEL = Regex(
        "(?iu)^\\s*(услуга|вид|отделени[ея](?:\\s*/\\s*кабинет)?|кабинет|врач|специалист|" +
            "дата(?:\\s+назначения)?|время|адрес|место|телефон|тел\\.?|начало|срок|название|" +
            "событие|встреча|собеседование|мероприят[а-яё]*|заказ|бронь|доставк[а-яё]*|" +
            "оплат[а-яё]*|стоимост[а-яё]*|пациент|фио|клиент|зал|стол|рейс|поезд|" +
            "самол[её]т|билет|аудитори[а-яё]*|печать|примечани[а-яё]*|рекомендац[а-яё]*|" +
            "памятк[а-яё]*)\\b",
    )
    private val LIST_HEADER_CUE = Regex(
        "(?iu)^\\s*(?:купить|список|чек[- ]?лист|чеклист|сделать|взять|с собой|не забыть|покупки|дела)\\b",
    )
    private val UNPUNCTUATED_HEAD = Regex(
        "(?iu)^\\s*(?:купить|список\\s+покупок|чек[- ]?лист|чеклист|список\\s+дел)\\b",
    )
    private val GENERIC_HEAD = Regex(
        "(?iu)^\\s*(?:с\\s+собой|взять\\s+с\\s+собой|не\\s+забыть|список|список\\s+дел|" +
            "чек[- ]?лист|чеклист|дела|покупки)\\s*$",
    )
    private val VOICE_LIST_HEAD = Regex(
        "(?iu)^\\s*(купить\\s+(?:продукты|покупки|еду)|список\\s+покупок|список\\s+дел|" +
            "чек[- ]?лист|чеклист)\\s+(.+)$",
    )
    private val DATE_OR_TIME = Regex(
        "(?iu)(?:\\d{1,2}[:.]\\d{2}|\\d{1,2}[./]\\d{1,2}|" +
            "\\d{1,2}\\s+(?:январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр)|" +
            "(?<![а-яё])(?:завтра|послезавтра|сегодня|утром|днем|вечером|ночью|" +
            "ежедневно|еженедельно|ежемесячно|кажд(?:ый|ую|ое|ого))(?![а-яё]))",
    )

    fun extractTextList(ocrText: String): TextList {
        if (ocrText.isBlank()) return TextList()
        val lines = ocrText.lines()

        // 1. Маркированные или нумерованные пункты.
        val bulletItems = ArrayList<String>()
        val bulletIndices = LinkedHashSet<Int>()
        for ((index, line) in lines.withIndex()) {
            val match = BULLET.matchEntire(line.trim()) ?: continue
            val item = cleanItem(match.groupValues[1], maxWords = 6) ?: continue
            bulletItems += item
            bulletIndices += index
        }
        if (bulletItems.size >= 2) {
            return TextList(dedupe(bulletItems), bulletIndices)
        }

        // 2. Перечисление в одной строке: «Купить продукты: молоко, хлеб, яйца».
        for ((index, line) in lines.withIndex()) {
            if (line.isBlank() || NOISE.containsMatchIn(line)) continue
            val match = INLINE.matchEntire(line.trim()) ?: continue
            val left = match.groupValues[1].trim()
            val right = match.groupValues[2].trim()
            if (left.isEmpty() || NON_LIST_LABEL.containsMatchIn(left)) continue
            val parts = when {
                right.contains(';') -> right.split(';')
                right.contains(',') -> right.split(',')
                else -> continue
            }
            val cleaned = parts.mapNotNull { cleanItem(it, maxWords = 6) }
            if (cleaned.size < 2) continue
            val head = cleanHead(left)
            return TextList(
                items = dedupe(cleaned),
                consumedLines = setOf(index),
                headByLine = if (head != null) mapOf(index to head) else emptyMap(),
            )
        }

        // 3. Заголовок со двоеточием, пункты на следующих строках.
        for ((index, line) in lines.withIndex()) {
            if (line.isBlank() || NOISE.containsMatchIn(line)) continue
            val match = HEADER.matchEntire(line.trim()) ?: continue
            val left = match.groupValues[1].trim()
            if (NON_LIST_LABEL.containsMatchIn(left) || !LIST_HEADER_CUE.containsMatchIn(left)) {
                continue
            }
            val itemIndices = ArrayList<Int>()
            val itemValues = ArrayList<String>()
            var next = index + 1
            while (next < lines.size && itemValues.size < 12) {
                val candidate = lines[next]
                if (candidate.isBlank()) break
                val trimmed = candidate.trim()
                if (HEADER.matches(trimmed) ||
                    NON_LIST_LABEL.containsMatchIn(trimmed) ||
                    NOISE.containsMatchIn(trimmed)
                ) {
                    break
                }
                val item = cleanItem(trimmed, maxWords = 6) ?: break
                itemIndices += next
                itemValues += item
                next++
            }
            if (itemValues.size >= 2) {
                return TextList(dedupe(itemValues), itemIndices.toSet())
            }
        }

        // 4. «Купить продукты» без двоеточия, далее короткие пункты построчно.
        val firstContent = lines.indexOfFirst { it.isNotBlank() }
        if (firstContent >= 0) {
            val head = lines[firstContent].trim()
            if (!NOISE.containsMatchIn(head) && UNPUNCTUATED_HEAD.containsMatchIn(head)) {
                val itemIndices = ArrayList<Int>()
                val itemValues = ArrayList<String>()
                var next = firstContent + 1
                while (next < lines.size && itemValues.size < 12) {
                    val candidate = lines[next]
                    if (candidate.isBlank()) break
                    val item = cleanItem(candidate.trim(), maxWords = 4) ?: break
                    itemIndices += next
                    itemValues += item
                    next++
                }
                if (itemValues.size >= 2) {
                    return TextList(dedupe(itemValues), itemIndices.toSet())
                }
            }
        }

        // 5. Голосовая диктовка без пунктуации: «купить продукты молоко хлеб яйца».
        for ((index, line) in lines.withIndex()) {
            if (line.isBlank() || NOISE.containsMatchIn(line)) continue
            val match = VOICE_LIST_HEAD.matchEntire(line.trim()) ?: continue
            val head = cleanHead(match.groupValues[1]) ?: continue
            val tail = match.groupValues[2].trim()
            if (tail.contains(',') || tail.contains(';') || tail.contains(':')) continue
            val items = tail.split(WHITESPACE).mapNotNull { word -> cleanItem(word, maxWords = 2) }
            if (items.size < 2) continue
            return TextList(
                items = dedupe(items),
                consumedLines = setOf(index),
                headByLine = mapOf(index to head),
            )
        }

        return TextList()
    }

    fun parseFieldChecklist(fieldValue: String, ocrText: String): List<String> {
        val trimmed = fieldValue.trim().trim('.', ';', ':')
        if (trimmed.isBlank() || PLACEHOLDER.matches(trimmed)) return emptyList()
        val parts = when {
            fieldValue.contains(';') -> fieldValue.split(';')
            fieldValue.contains('\n') -> fieldValue.lines()
            fieldValue.contains(',') -> fieldValue.split(',')
            else -> listOf(fieldValue)
        }
        val cleaned = parts.mapNotNull { cleanItem(it, maxWords = 10, rejectTemporal = false) }
        if (cleaned.size < 2) return emptyList()
        return ground(cleaned, ocrText)
    }

    fun extractChecklist(fieldValue: String, ocrText: String): List<String> {
        val fromModel = parseFieldChecklist(fieldValue, ocrText)
        if (fromModel.isNotEmpty()) return fromModel
        if (ocrText.isBlank()) return emptyList()
        return extractTextList(ocrText).items
    }

    private fun cleanHead(raw: String): String? {
        val head = WHITESPACE.replace(raw, " ").trim().trim('"', '«', '»', ' ')
        if (head.length < 2 || head.length > 60) return null
        if (GENERIC_HEAD.matches(head)) return null
        return head
    }

    private fun cleanItem(
        raw: String,
        maxWords: Int = 8,
        rejectTemporal: Boolean = true,
    ): String? {
        var value = WHITESPACE.replace(raw, " ").trim()
        value = BULLET_PREFIX.replace(value, "").trim()
        value = value.trim(' ', ';', ',', '.', ':', '-', '–', '—', '"', '«', '»')
        if (value.length < 2 || value.length > 80) return null
        if (PLACEHOLDER.matches(value)) return null
        if (value.split(' ').size > maxWords) return null
        if (rejectTemporal && DATE_OR_TIME.containsMatchIn(value)) return null
        return value.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun ground(items: List<String>, ocrText: String): List<String> {
        if (ocrText.isBlank()) return dedupe(items)
        val source = EventHeuristics.normalize(ocrText)
        return dedupe(items.filter { isGrounded(it, source) })
    }

    private fun isGrounded(item: String, normalizedSource: String): Boolean {
        val norm = EventHeuristics.normalize(item).trim()
        if (norm.isBlank()) return false
        if (normalizedSource.contains(norm)) return true
        val tokens = WORD.findAll(norm).map { it.value }.filter { it.length >= 3 }.toList()
        if (tokens.isEmpty()) return false
        return tokens.all { token ->
            normalizedSource.contains(token) ||
                (token.length >= 4 && normalizedSource.contains(token.dropLast(1)))
        }
    }

    private fun dedupe(items: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<String>(items.size)
        for (item in items) {
            if (seen.add(EventHeuristics.normalize(item))) result += item
        }
        return result
    }
}
