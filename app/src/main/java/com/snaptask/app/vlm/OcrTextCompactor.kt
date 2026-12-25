package com.snaptask.app.vlm

import com.snaptask.app.ocr.OcrLayout

/**
 * Сжимает распознанный текст до значимых строк перед передачей языковой модели.
 * Это уменьшает промпт (и время prefill) в несколько раз, отбрасывая меню,
 * юридические подписи и прочий служебный шум.
 */
object OcrTextCompactor {

    private val LABEL = Regex(
        "(?iu)^\\s*(услуга|вид|отделени[ея]|кабинет|врач|специалист|дата(\\s+назначения)?|" +
            "время|адрес|место|телефон|тел\\.|начало|срок|название|событие|встреча|собеседование|" +
            "мероприят|заказ|бронь|доставк|оплат|стоимост|пациент|фио|клиент|зал|стол|рейс|поезд|" +
            "самол[её]т|билет|аудитори)\\b",
    )
    private val LABEL_WORDS = Regex(
        "(?iu)\\b(услуга|вид|отделение|кабинет|врач|специалист|дата|назначения|время|адрес|место|" +
            "телефон|начало|срок|название|событие|встреча|собеседование|мероприятие|заказ|бронь|" +
            "доставка|оплата|стоимость|пациент|фио|клиент|зал|стол|рейс|поезд|самолёт|самолет|" +
            "билет|аудитория)\\b",
    )
    private val WHEN = Regex(
        "(?iu)(\\d{1,2}[./]\\d{1,2}([./]\\d{2,4})?|\\b\\d{1,2}:\\d{2}\\b|\\b(завтра|сегодня|послезавтра)\\b|" +
            "\\d{1,2}\\s+(январ|феврал|март|апрел|ма[йя]|июн|июл|август|сентябр|октябр|ноябр|декабр))",
    )
    private val NOISE = Regex(
        "(?iu)(записать пациента|запись завершена|записан на услугу|обычн[а-яё]*|уведомление|" +
            "регистратура|талон на прием|распечат|печать:|пациент прошел|амбулаторн|" +
            "https?://|www\\.|\\.ru/|\\.com/)",
    )
    private val PLACE_LINE = Regex("(?iu)отделени|кабинет|адрес|место|описание")
    private val WHITESPACE = Regex("\\s+")
    private const val MAX_CHARS = 1200

    fun compact(ocrText: String): String {
        val lines = OcrLayout.clean(ocrText).lines()
            .map { WHITESPACE.replace(it, " ").trim() }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        if (lines.any { " | " in it }) {
            val layout = lines.filterNot(NOISE::containsMatchIn).joinToString("\n")
            return limit(layout)
        }

        val picked = sortedSetOf<Int>()
        for ((index, line) in lines.withIndex()) {
            var matched = LABEL.containsMatchIn(line)
            if (matched) {
                val rest = LABEL_WORDS.replace(line, "").trim(' ', ':', '/', '-', '–', '.')
                if (rest.length < 2) matched = false
            }
            if (NOISE.containsMatchIn(line)) matched = false
            val byWhen = WHEN.containsMatchIn(line) && line.length < 90 && !NOISE.containsMatchIn(line)
            if (matched || byWhen) {
                picked += index
                if (index + 1 < lines.size && PLACE_LINE.containsMatchIn(line)) {
                    val next = lines[index + 1]
                    if (next.length <= 40 && !LABEL.containsMatchIn(next) && !NOISE.containsMatchIn(next)) {
                        picked += index + 1
                    }
                }
            }
        }

        if (picked.isEmpty()) {
            val usable = lines.indices.filter { !NOISE.containsMatchIn(lines[it]) }
            picked += usable.take(8)
        } else if (picked.size <= 3) {
            val firstIndex = picked.first()
            val lastIndex = picked.last()
            var added = 0
            for (index in firstIndex - 1 downTo 0) {
                if (added >= 2) break
                val line = lines[index]
                if (NOISE.containsMatchIn(line) || index in picked) continue
                picked += index
                added++
            }
            added = 0
            for (index in lastIndex + 1 until lines.size) {
                if (added >= 2) break
                val line = lines[index]
                if (NOISE.containsMatchIn(line) || index in picked) continue
                picked += index
                added++
            }
        }

        return limit(picked.map { lines[it] }.distinct().joinToString("\n"))
    }

    private fun limit(result: String): String {
        if (result.length <= MAX_CHARS) return result
        return result.substring(0, MAX_CHARS).substringBeforeLast('\n', result.substring(0, MAX_CHARS))
    }
}
