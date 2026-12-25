package com.snaptask.app.data.backup

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Офлайн-экспорт задач в iCalendar (RFC 5545) для импорта в любой календарь.
 * События создаются для активных (не удалённых и не выполненных) задач со сроком.
 */
object IcsExporter {

    private const val CRLF = "\r\n"
    private const val MAX_OCTETS = 75
    private const val EVENT_DURATION_MS = 60 * 60 * 1000L
    private val UTC: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun export(tasks: List<TaskEntity>, now: Long = System.currentTimeMillis()): String {
        val lines = ArrayList<String>()
        lines += "BEGIN:VCALENDAR"
        lines += "VERSION:2.0"
        lines += "PRODID:-//SnapTask//SnapTask 1.2.0//RU"
        lines += "CALSCALE:GREGORIAN"
        lines += "METHOD:PUBLISH"
        lines += "X-WR-CALNAME:SnapTask"

        val stamp = UTC.format(Instant.ofEpochMilli(now))
        tasks
            .filter { it.deletedAt == null && !it.isCompleted && it.dueAt != null }
            .sortedWith(compareBy<TaskEntity>({ it.dueAt }, { it.id }))
            .forEach { task -> appendEvent(lines, task, task.dueAt!!, stamp) }

        lines += "END:VCALENDAR"
        return lines.joinToString(CRLF) { fold(it) } + CRLF
    }

    fun rrule(recurrenceUnit: Int): String? = when (RecurrenceUnit.fromValue(recurrenceUnit)) {
        RecurrenceUnit.NONE -> null
        RecurrenceUnit.DAILY -> "FREQ=DAILY"
        RecurrenceUnit.WEEKLY -> "FREQ=WEEKLY"
        RecurrenceUnit.MONTHLY -> "FREQ=MONTHLY"
        RecurrenceUnit.WEEKDAYS -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
        RecurrenceUnit.BIWEEKLY -> "FREQ=WEEKLY;INTERVAL=2"
        RecurrenceUnit.YEARLY -> "FREQ=YEARLY"
    }

    fun trigger(offsetMinutes: Int): String = when {
        offsetMinutes % 1440 == 0 -> "-P${offsetMinutes / 1440}D"
        else -> "-PT${offsetMinutes}M"
    }

    fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace("\n", "\\n")

    /** Перенос длинных строк по 75 октетов UTF-8 с ведущим пробелом у продолжений. */
    fun fold(line: String): String {
        if (line.toByteArray(Charsets.UTF_8).size <= MAX_OCTETS) return line
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        var currentBytes = 0
        var isFirst = true
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            val text = String(Character.toChars(codePoint))
            val charBytes = text.toByteArray(Charsets.UTF_8).size
            val limit = if (isFirst) MAX_OCTETS else MAX_OCTETS - 1
            if (currentBytes + charBytes > limit && current.isNotEmpty()) {
                chunks += current.toString()
                current.clear()
                currentBytes = 0
                isFirst = false
            }
            current.append(text)
            currentBytes += charBytes
            index += Character.charCount(codePoint)
        }
        if (current.isNotEmpty()) chunks += current.toString()
        return chunks.mapIndexed { i, chunk -> if (i == 0) chunk else " $chunk" }
            .joinToString(CRLF)
    }

    private fun appendEvent(
        lines: MutableList<String>,
        task: TaskEntity,
        dueAt: Long,
        stamp: String,
    ) {
        lines += "BEGIN:VEVENT"
        lines += "UID:snaptask-task-${task.id}@local"
        lines += "DTSTAMP:$stamp"
        lines += "DTSTART:${UTC.format(Instant.ofEpochMilli(dueAt))}"
        val duration = task.durationMinutes?.takeIf { it in 1..1440 }?.times(60_000L) ?: EVENT_DURATION_MS
        lines += "DTEND:${UTC.format(Instant.ofEpochMilli(dueAt + duration))}"
        lines += "SUMMARY:${escape(task.title)}"
        val notes = task.notes.trim()
        if (notes.isNotEmpty()) {
            lines += "DESCRIPTION:${escape(notes)}"
        }
        rrule(task.recurrenceUnit)?.let { rule ->
            val until = task.recurrenceUntil?.let { ";UNTIL=${UTC.format(Instant.ofEpochMilli(it))}" }.orEmpty()
            lines += "RRULE:$rule$until"
        }

        val offsets = ReminderOffsets.scheduled(ReminderOffsets.parse(task.reminderOffsets))
        offsets.forEach { minutes ->
            lines += "BEGIN:VALARM"
            lines += "ACTION:DISPLAY"
            lines += "DESCRIPTION:${escape("SnapTask: " + ReminderOffsets.labelLower(minutes) + " до срока")}"
            lines += "TRIGGER:${trigger(minutes)}"
            lines += "END:VALARM"
        }
        lines += "END:VEVENT"
    }
}
