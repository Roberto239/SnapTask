package com.snaptask.app.study

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.vlm.EventExtraction
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TreeMap
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * Pure parsers for timetable files: iCalendar, CSV/TSV and XLSX.
 * Kept free of Android framework classes so the whole import format layer can be
 * verified with ordinary JVM unit tests.
 */
internal object ScheduleFormats {
    const val MAX_FILE_BYTES = 15 * 1024 * 1024
    private const val MAX_XML_BYTES = 12L * 1024 * 1024
    private const val MAX_ZIP_UNPACKED = 48L * 1024 * 1024

    // ---- iCalendar -------------------------------------------------------------------------

    fun parseIcs(
        text: String,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<ImportedClass> {
        val unfolded = text.replace("\r\n", "\n").replace('\r', '\n')
            .replace(Regex("\n[ \t]"), "")
        val events = ArrayList<Map<String, String>>()
        var current: MutableMap<String, String>? = null
        for (line in unfolded.lineSequence()) {
            when (line.uppercase()) {
                "BEGIN:VEVENT" -> current = linkedMapOf()
                "END:VEVENT" -> {
                    current?.let(events::add)
                    current = null
                }
                else -> if (current != null) {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val property = line.substring(0, colon).split(';')
                        val key = property.first().uppercase()
                        val value = line.substring(colon + 1)
                        if (current.putIfAbsent(key, value) == null && (key == "DTSTART" || key == "DTEND")) {
                            val tz = property.firstOrNull { it.startsWith("TZID=", ignoreCase = true) }
                            if (tz != null) current["$key.TZID"] = tz.substringAfter('=').trim('"')
                        }
                    }
                }
            }
        }
        val result = ArrayList<ImportedClass>()
        for (event in events) {
            val title = unescapeIcs(event["SUMMARY"].orEmpty()).trim().take(160)
            if (title.length < 2) continue
            val start = parseIcsTime(event["DTSTART"].orEmpty(), zone, event["DTSTART.TZID"]) ?: continue
            val end = event["DTEND"]?.let { parseIcsTime(it, zone, event["DTEND.TZID"]) }
            val endTime = end?.takeIf { it.date == start.date && it.time != start.time }?.time
            val location = unescapeIcs(event["LOCATION"].orEmpty()).trim()
            val notes = unescapeIcs(event["DESCRIPTION"].orEmpty()).replace(Regex("\\s+"), " ").trim()
            val description = buildString {
                if (location.isNotBlank()) append(location.take(160))
                if (notes.isNotBlank() && !notes.equals(location, ignoreCase = true)) {
                    if (isNotBlank()) append(" · ")
                    append(notes.take(300))
                }
            }
            val rule = parseRrule(event["RRULE"].orEmpty(), start, zone)
            for (first in rule.firstDates.ifEmpty { listOf(start.date) }) {
                val date = nextDateFor(first, rule.recurrence, today)
                if (rule.until != null && date > rule.until) continue
                val until = rule.until
                result += ImportedClass(
                    event = EventExtraction(
                        title = title,
                        description = description,
                        date = date,
                        time = start.time,
                        category = "Учёба",
                        priority = TaskPriority.NORMAL,
                        recurrence = rule.recurrence,
                        checklist = emptyList(),
                        rawText = "ICS · $title",
                        durationMs = 0L,
                        generatedTokens = 0,
                        endTime = endTime,
                    ),
                    until = until,
                )
            }
        }
        return result
    }

    private data class Rule(
        val recurrence: RecurrenceUnit,
        val firstDates: List<LocalDate> = emptyList(),
        val until: LocalDate? = null,
    )

    private val weekdays = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

    private fun parseRrule(value: String, start: IcsTime, zone: ZoneId): Rule {
        if (value.isBlank()) return Rule(RecurrenceUnit.NONE)
        val anchor = start.date
        val parts = value.split(';').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq).uppercase() to part.substring(eq + 1).uppercase()
        }.toMap()
        val interval = parts["INTERVAL"]?.toIntOrNull()?.coerceIn(1, 10) ?: 1
        val recurrence = when (parts["FREQ"]) {
            "DAILY" -> if (interval == 1) RecurrenceUnit.DAILY else RecurrenceUnit.NONE
            "WEEKLY" -> if (interval == 2) RecurrenceUnit.BIWEEKLY else if (interval == 1) RecurrenceUnit.WEEKLY else RecurrenceUnit.NONE
            "MONTHLY" -> if (interval == 1) RecurrenceUnit.MONTHLY else RecurrenceUnit.NONE
            "YEARLY" -> if (interval == 1) RecurrenceUnit.YEARLY else RecurrenceUnit.NONE
            else -> RecurrenceUnit.NONE
        }
        val weekly = recurrence == RecurrenceUnit.WEEKLY || recurrence == RecurrenceUnit.BIWEEKLY
        val firstDates = if (weekly && "BYDAY" in parts) {
            val weekStart = weekdays.indexOf(parts["WKST"] ?: "MO").coerceAtLeast(0)
            val original = anchor.minusDays(start.shiftDays)
            val first = anchor.minusDays((original.dayOfWeek.value - 1 - weekStart + 7L) % 7)
            parts.getValue("BYDAY").split(',').distinct().map { day ->
                val index = weekdays.indexOf(day)
                require(index >= 0) { "Не удалось определить день недели в ICS" }
                val date = first.plusDays((index - weekStart + 7L) % 7)
                if (date < anchor) date.plusWeeks(interval.toLong()) else date
            }
        } else emptyList()
        var until = parts["UNTIL"]?.let {
            val limit = requireNotNull(parseIcsTime(it, zone)) { "Проверьте дату окончания повтора в ICS" }
            if (limit.time != null && start.time != null && limit.time < start.time) limit.date.minusDays(1)
            else limit.date
        }
        val count = parts["COUNT"]?.let {
            requireNotNull(it.toIntOrNull()?.takeIf { n -> n in 1..1000 }) { "В ICS поддерживается от 1 до 1000 повторов" }
        }
        if (until == null && count != null) {
            until = when {
                weekly -> {
                    // COUNT limits the whole series, including dates before today, across all BYDAY streams.
                    val cycle = firstDates.ifEmpty { listOf(anchor) }.sorted()
                    val cycles = (count - 1) / cycle.size
                    cycle[(count - 1) % cycle.size].plusWeeks(cycles.toLong() * interval)
                }
                recurrence == RecurrenceUnit.DAILY -> anchor.plusDays((count - 1).toLong())
                recurrence == RecurrenceUnit.MONTHLY -> anchor.plusMonths((count - 1).toLong())
                recurrence == RecurrenceUnit.YEARLY -> anchor.plusYears((count - 1).toLong())
                else -> null
            }
        }
        return Rule(recurrence, firstDates, until)
    }

    private fun nextDateFor(start: LocalDate, recurrence: RecurrenceUnit, today: LocalDate): LocalDate {
        if (recurrence == RecurrenceUnit.NONE || !start.isBefore(today)) return start
        return when (recurrence) {
            RecurrenceUnit.DAILY -> today
            RecurrenceUnit.WEEKLY -> StudySchedule.nextWeekday(today, start.dayOfWeek)
            RecurrenceUnit.BIWEEKLY -> start.plusDays((today.toEpochDay() - start.toEpochDay() + 13) / 14 * 14)
            RecurrenceUnit.MONTHLY -> {
                var date = start
                while (date.isBefore(today)) date = date.plusMonths(1)
                date
            }
            RecurrenceUnit.WEEKDAYS -> {
                var date = today
                while (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) date = date.plusDays(1)
                date
            }
            RecurrenceUnit.YEARLY -> {
                var date = start
                while (date.isBefore(today)) date = date.plusYears(1)
                date
            }
            RecurrenceUnit.NONE -> start
        }
    }

    private data class IcsTime(val date: LocalDate, val time: LocalTime?, val shiftDays: Long = 0)

    private fun parseIcsTime(raw: String, zone: ZoneId, tzid: String? = null): IcsTime? {
        val value = raw.trim()
        val dateOnly = Regex("^(\\d{4})(\\d{2})(\\d{2})$").matchEntire(value)
        if (dateOnly != null) {
            return runCatching {
                IcsTime(LocalDate.of(dateOnly.groupValues[1].toInt(), dateOnly.groupValues[2].toInt(), dateOnly.groupValues[3].toInt()), null)
            }.getOrNull()
        }
        val full = Regex("^(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})?(Z)?$").matchEntire(value) ?: return null
        val source = when {
            full.groupValues[7] == "Z" -> ZoneOffset.UTC
            tzid == null -> null
            else -> requireNotNull(runCatching { ZoneId.of(tzid) }.getOrNull()) {
                "Неизвестный часовой пояс ICS. Экспортируйте календарь в UTC."
            }
        }
        return runCatching {
            val local = LocalDateTime.of(
                LocalDate.of(full.groupValues[1].toInt(), full.groupValues[2].toInt(), full.groupValues[3].toInt()),
                LocalTime.of(full.groupValues[4].toInt(), full.groupValues[5].toInt(), full.groupValues[6].ifBlank { "0" }.toInt()),
            )
            val converted = if (source == null) local else local.atZone(source).withZoneSameInstant(zone).toLocalDateTime()
            IcsTime(converted.toLocalDate(), converted.toLocalTime(), converted.toLocalDate().toEpochDay() - local.toLocalDate().toEpochDay())
        }.getOrNull()
    }

    private fun unescapeIcs(value: String): String = value
        .replace("\\N", "\n").replace("\\n", "\n")
        .replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    // ---- XLSX ------------------------------------------------------------------------------

    fun parseXlsx(bytes: ByteArray): List<List<String>> {
        var shared: List<String> = emptyList()
        val sheets = TreeMap<Int, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.replace('\\', '/')
                val wanted = name == "xl/sharedStrings.xml" ||
                    Regex("^xl/worksheets/sheet(\\d+)\\.xml$").matches(name)
                if (!wanted) continue
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var entryBytes = 0L
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    entryBytes += read
                    total += read
                    require(entryBytes <= MAX_XML_BYTES && total <= MAX_ZIP_UNPACKED) { "Файл XLSX слишком большой" }
                    out.write(buffer, 0, read)
                }
                if (name == "xl/sharedStrings.xml") {
                    shared = parseSharedStrings(document(out.toByteArray()))
                } else {
                    val number = Regex("sheet(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    sheets[number] = out.toByteArray()
                }
            }
        }
        val first = sheets.values.firstOrNull() ?: error("В файле XLSX нет листов")
        return parseSheet(document(first), shared)
    }

    /** DOM parsing is bounded by MAX_XML_BYTES and refuses DOCTYPE/external entities. */
    private fun document(bytes: ByteArray): Document = try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        factory.isExpandEntityReferences = false
        runCatching { factory.isXIncludeAware = false }
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.parse(ByteArrayInputStream(bytes))
    } catch (e: Exception) {
        throw IllegalArgumentException("Файл XLSX повреждён", e)
    }

    private fun parseSharedStrings(doc: Document): List<String> {
        val items = doc.getElementsByTagName("si")
        val result = ArrayList<String>(items.length)
        for (i in 0 until items.length) {
            val si = items.item(i) as? Element ?: continue
            val texts = si.getElementsByTagName("t")
            val current = StringBuilder()
            for (j in 0 until texts.length) current.append(texts.item(j).textContent.orEmpty())
            result += current.toString()
        }
        return result
    }

    private fun parseSheet(doc: Document, shared: List<String>): List<List<String>> {
        val rows = TreeMap<Int, TreeMap<Int, String>>()
        var nextRow = 1
        val rowNodes = doc.getElementsByTagName("row")
        for (i in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val rowIndex = rowEl.getAttribute("r").toIntOrNull() ?: nextRow
            nextRow = rowIndex + 1
            val columns = rows.getOrPut(rowIndex) { TreeMap() }
            var nextCol = 0
            val cellNodes = rowEl.getElementsByTagName("c")
            for (j in 0 until cellNodes.length) {
                val cell = cellNodes.item(j) as? Element ?: continue
                var colIndex = columnIndex(cell.getAttribute("r").orEmpty())
                if (colIndex < 0) colIndex = nextCol
                nextCol = colIndex + 1
                val type = cell.getAttribute("t").orEmpty()
                val raw = when (type) {
                    "inlineStr" -> {
                        val texts = cell.getElementsByTagName("t")
                        buildString { for (k in 0 until texts.length) append(texts.item(k).textContent.orEmpty()) }
                    }
                    else -> cell.getElementsByTagName("v").item(0)?.textContent.orEmpty()
                }
                val text = if (type == "s") {
                    raw.trim().toIntOrNull()?.let(shared::getOrNull).orEmpty()
                } else raw.trim()
                if (text.isNotBlank()) columns[colIndex] = text
            }
        }
        return rows.values.map { columns ->
            val max = columns.keys.maxOrNull() ?: -1
            val list = MutableList(max + 1) { "" }
            columns.forEach { (col, text) -> if (col in list.indices) list[col] = text }
            list
        }.filter { row -> row.any { it.isNotBlank() } }
    }

    private fun columnIndex(ref: String): Int {
        var result = 0
        var letters = 0
        for (char in ref) {
            if (char in 'A'..'Z') {
                result = result * 26 + (char - 'A' + 1)
                letters++
                if (letters > 3) return -1
            } else break
        }
        return if (letters == 0) -1 else result - 1
    }

    // ---- CSV/TSV ---------------------------------------------------------------------------

    fun parseDelimited(text: String): List<List<String>> {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (clean.isBlank()) return emptyList()
        val firstLine = clean.lineSequence().first()
        val delimiter = listOf(';', '\t', ',').maxByOrNull { firstLine.count { c -> c == it } } ?: ';'
        if (firstLine.count { it == delimiter } == 0) return emptyList()
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < clean.length) {
            val c = clean[i]
            when {
                quoted && c == '"' && i + 1 < clean.length && clean[i + 1] == '"' -> {
                    cell.append('"'); i++
                }
                c == '"' -> quoted = !quoted
                !quoted && c == delimiter -> {
                    row.add(cell.toString().trim()); cell.setLength(0)
                }
                !quoted && c == '\n' -> {
                    row.add(cell.toString().trim()); cell.setLength(0)
                    if (row.any { it.isNotBlank() }) rows.add(row)
                    row = ArrayList()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString().trim())
            if (row.any { it.isNotBlank() }) rows.add(row)
        }
        return rows
    }
}
