package com.snaptask.app.ocr

import kotlin.math.abs

/** Формат документа одинаков для локального разбора и внешних провайдеров. */
object OcrLayout {
    private val spaces = Regex("""[\s\u00a0\u200b]+""")
    private val url = Regex(
        """(?iu)(?:https?\s*:\s*//|www\.|(?:[\p{L}\d-]+\.)+(?:ru|рф|com|net|org|io|edu|gov|app|me|su|by|kz|online)\b)\S*""",
    )
    private val service = Regex(
        """(?iu)(?:вы\s+не\s+можете\s+записаться|не\s+можете\s+записаться|в\s+этом\s+элементе\s+курса|""" +
            """предстоящие\s+промежутки\s+времени|записать\s+пациента|запись\s+завершена|записан\s+на\s+услугу|""" +
            """регистратура\s*[-–—:]|талон\s+на\s+при[её]м|пациент\s+прош[её]л|распечатать|печать:|""" +
            """политика\s+конфиденциальности|все\s+права\s+защищены|принять\s+cookie|скачать\s+приложение)""",
    )
    private val navigation = Regex(
        """(?iu)^(?:(?:меню|назад|впер[её]д|главная(?: страница)?|главное меню|уведомления|профиль|настройки|""" +
            """мои курсы|личный кабинет|поиск|поделиться|войти|выход|закрыть|записаться|отмена|подробнее|""" +
            """открыть в приложении|расписание|календарь|домой|сообщения|ещ[её]|home|menu|back|search)(?:[\s|•›>:/]+|$))+$""",
    )
    private val clock = Regex("""(?<!\d)(?:[01]?\d|2[0-3]):[0-5]\d(?!\d)""")
    private val status = Regex(
        """(?iu)^(?:\d{1,2}:\d\d\s+(?:\d{1,3}%?|(?:[^\s]{1,2}\s+)*.*(?:[345](?:\.5)?g|lte|wi-?fi|%|bluetooth).*)|""" +
            """[*✱][\p{L}\d|]{1,8}|[пn]\s*\d{2,3}|(?:[lіi| ]{0,6})(?:[345]g|lte|wi-?fi)\s*\d{0,3}%?|\d{1,3}\s*%)$""",
    )
    private val heading = Regex(
        """(?iu)^(?:дата(?: и время)?|день|время|начало|конец|окончание|учитель|преподаватель|лектор|""" +
            """врач|специалист|предмет|дисциплина|занятие|мероприятие|название|событие|место|зал|""" +
            """аудитория|ауд\.?|кабинет|каб\.?|адрес|группа|тема|фио|примечание)$""",
    )
    private val temporalHeading = Regex("""(?iu)^(?:дата|день|время|начало)""")
    private val dateStart = Regex(
        """(?iu)^(?:понедельник|вторник|среда|четверг|пятница|суббота|воскресенье|сегодня|завтра|""" +
            """\d{1,2}[./]\d{1,2}|\d{4}-\d\d-\d\d|\d{1,2}\s+\p{L}{3,})""",
    )
    private val timeGap = Regex("""(?<=\d)\s*[-–—−]\s*(?=\d{1,2}:\d{2})""")
    private val clockSpacing = Regex("""(?<!\d)([012]?\d)\s*[:;]\s*([0-5]\d)(?!\d)""")
    private val splitRange = Regex("""(?<=\d)\s*[-–—−]\s*$""")
    private val spuriousGlyph = Regex("""(?iu)^(?:п|по|пон|поо|пины|пме|поды|[оoеe])$""")
    // «10:00 105» (время и номер кабинета из разных ячеек) подходит под шаблон статус-бара
    // «10:00 4G 90%», поэтому для склеенной строки таблицы делаем исключение.
    private val timeAndNumbers = Regex("""(?<![\d:])\d{1,2}:\d{2}(?:\s+\d{1,4}){1,4}""")

    internal fun isNoise(value: String): Boolean {
        val line = value.trim()
        return line.isEmpty() || status.matches(line) || navigation.matches(line) ||
            service.containsMatchIn(line) || url.containsMatchIn(line)
    }

    /** Повторный вызов для текстов без координат (старые снимки, импорт) сохраняет структуру таблицы. */
    fun clean(text: String): String {
        val lines = text.lineSequence().map { normalize(url.replace(it, " ")) }
            .filter { it.any(Char::isLetterOrDigit) && !isNoise(it) }
            .toList()
        val document = ArrayList<String>()
        for ((index, line) in lines.withIndex()) {
            if (index < 2 && clock.matches(line) && lines.drop(index + 1).any {
                    clock.containsMatchIn(it) && (timeGap.containsMatchIn(it) ||
                        splitRange.containsMatchIn(it) || dateStart.containsMatchIn(it))
                }
            ) continue
            if (spuriousGlyph.matches(line) && (index < 2 || index >= lines.size - 2)) continue
            val previous = document.lastOrNull()
            if (previous != null && splitRange.containsMatchIn(previous) &&
                clock.containsMatchIn(previous) && clock.find(line)?.range?.first == 0
            ) {
                document[document.lastIndex] = normalize("$previous $line")
            } else {
                document += line
            }
        }
        return document.joinToString("\n")
    }

    private fun normalize(text: String): String {
        val compact = spaces.replace(text, " ").trim()
        return timeGap.replace(clockSpacing.replace(compact, "$1:$2"), "–")
    }

    internal fun edgeIcon(box: TextBox, imageHeight: Int): Boolean =
        imageHeight > 0 && (box.bottom < imageHeight * .085 || box.top > imageHeight * .88)

    private data class Part(val text: String, val box: TextBox) {
        val center get() = (box.top + box.bottom) / 2
    }

    /** Вертикальное выравнивание относительно первой рамки исключает «цепочку» соседних строк. */
    private fun rows(parts: List<Part>): List<List<Part>> {
        val rows = ArrayList<MutableList<Part>>()
        for (part in parts.sortedBy { it.center }) {
            val reference = rows.lastOrNull()?.first()
            if (reference == null || abs(reference.center - part.center) >
                .55 * minOf(reference.box.height, part.box.height)
            ) {
                rows.add(mutableListOf(part))
            } else {
                rows.last().add(part)
            }
        }
        return rows.map { row -> row.sortedBy { it.box.left } }
    }

    fun document(lines: List<OcrLine>, imageHeight: Int = 0): String {
        if (lines.any { it.box == null }) return clean(lines.joinToString("\n") { RussianOcr.repair(it.text) })
        val parts = lines.mapNotNull { line ->
            val box = requireNotNull(line.box)
            val text = normalize(RussianOcr.repair(url.replace(line.text, " ")))
            val edge = edgeIcon(box, imageHeight)
            when {
                isNoise(text) || box.width <= 0 || box.height <= 0 -> null
                edge && (clock.matches(text) || text.length <= 3 || line.confidence < .65f) -> null
                line.confidence < .55f && !clock.containsMatchIn(text) -> null
                spuriousGlyph.matches(text) && line.confidence < .90f -> null
                else -> Part(text, box)
            }
        }
        val result = ArrayList<String>()
        var table: Table? = null
        var bottom = 0
        for (row in rows(parts)) {
            val text = row.joinToString(" ") { it.text }
            if (isNoise(text) && !timeAndNumbers.matches(text.trim())) continue
            val gap = row.minOf { it.box.top } - bottom
            val height = row.maxOf { it.box.height }
            bottom = row.maxOf { it.box.bottom }
            val labels = row.filter { heading.matches(it.text) }
            if (labels.size >= 2 && labels.any { temporalHeading.containsMatchIn(it.text) }) {
                table?.flush()
                table = Table(labels, result)
                result += labels.joinToString(" | ") { it.text }
                continue
            }
            if (table != null && gap > 2.5 * height && table.hasContent) {
                table.flush()
                table = null
            }
            if (table != null) {
                table.append(row, gap, height)
                continue
            }
            // В таблице без шапки сохраняем широкие межколоночные пробелы.
            result += buildString {
                row.forEachIndexed { i, part ->
                    if (i > 0) {
                        val wide = part.box.left - row[i - 1].box.right > height * 1.35
                        append(if (wide && (clock.containsMatchIn(text) || dateStart.containsMatchIn(text))) " | " else " ")
                    }
                    append(part.text)
                }
            }
        }
        table?.flush()
        return clean(result.joinToString("\n"))
    }

    private class Table(private val labels: List<Part>, private val result: MutableList<String>) {
        private val cells = List(labels.size) { StringBuilder() }
        val hasContent get() = cells.any { it.isNotEmpty() }

        fun append(row: List<Part>, gap: Int, height: Int) {
            val parts = row.map { part ->
                // Сохраняем пустые ячейки. Длинное имя может выходить за центр своего столбца.
                labels.indexOfLast { it.box.left <= part.box.left + height * .8 }.coerceAtLeast(0) to part.text
            }
            val newRecord = parts.any { (i, text) ->
                val old = cells[i]
                val temporal = temporalHeading.containsMatchIn(labels[i].text)
                temporal && old.isNotEmpty() && (
                    (dateStart.containsMatchIn(text) && (dateStart.containsMatchIn(old) || clock.containsMatchIn(old))) ||
                        (clock.containsMatchIn(text) && clock.containsMatchIn(old) && !splitRange.containsMatchIn(old))
                    )
            }
            if (newRecord || gap > height * 1.25) flush()
            for ((i, part) in parts) {
                val cell = cells[i]
                if (cell.isNotEmpty()) cell.append(' ')
                cell.append(part)
            }
        }

        fun flush() {
            if (hasContent) result += cells.dropLastWhile { it.isEmpty() }.joinToString(" | ") { normalize(it.toString()) }
            cells.forEach { it.clear() }
        }
    }
}
