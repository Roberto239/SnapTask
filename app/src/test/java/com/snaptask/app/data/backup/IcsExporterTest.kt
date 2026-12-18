package com.snaptask.app.data.backup

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.RecurrenceUnit
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcsExporterTest {

    private val now = Instant.parse("2026-12-15T10:00:00Z").toEpochMilli()
    private val due = Instant.parse("2026-12-16T07:30:00Z").toEpochMilli()

    @Test
    fun `exports active tasks with recurrence notes and alarms`() {
        val tasks = listOf(
            TaskEntity(
                id = 7,
                title = "Сдать отчёт, важно; срочно",
                notes = "Строка 1\nСтрока 2",
                dueAt = due,
                recurrenceUnit = RecurrenceUnit.WEEKDAYS.value,
                reminderOffsets = "1440,60,15",
            ),
            TaskEntity(id = 8, title = "Выполнено", isCompleted = true, dueAt = due),
            TaskEntity(id = 9, title = "В корзине", dueAt = due, deletedAt = now),
            TaskEntity(id = 10, title = "Без срока", dueAt = null),
        )

        val ics = IcsExporter.export(tasks, now)

        assertTrue(ics.endsWith("\r\n"))
        assertTrue(ics.contains("BEGIN:VCALENDAR\r\n"))
        assertTrue(ics.contains("BEGIN:VEVENT\r\n"))
        assertTrue(ics.contains("UID:snaptask-task-7@local\r\n"))
        assertTrue(ics.contains("DTSTAMP:20261215T100000Z\r\n"))
        assertTrue(ics.contains("DTSTART:20261216T073000Z\r\n"))
        assertTrue(ics.contains("DTEND:20261216T083000Z\r\n"))
        assertTrue(ics.contains("SUMMARY:Сдать отчёт\\, важно\\; срочно\r\n"))
        assertTrue(ics.contains("DESCRIPTION:Строка 1\\nСтрока 2\r\n"))
        assertTrue(ics.contains("RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR\r\n"))
        assertTrue(ics.contains("TRIGGER:-P1D\r\n"))
        assertTrue(ics.contains("TRIGGER:-PT60M\r\n"))
        assertTrue(ics.contains("TRIGGER:-PT15M\r\n"))
        assertEquals(3, Regex("BEGIN:VALARM").findAll(ics).count())
        assertFalse(ics.contains("Выполнено"))
        assertFalse(ics.contains("В корзине"))
        assertFalse(ics.contains("Без срока"))
        assertFalse(ics.contains("UID:snaptask-task-8"))
    }

    @Test
    fun `rrule covers every recurrence unit`() {
        assertNull(IcsExporter.rrule(RecurrenceUnit.NONE.value))
        assertEquals("FREQ=DAILY", IcsExporter.rrule(RecurrenceUnit.DAILY.value))
        assertEquals("FREQ=WEEKLY", IcsExporter.rrule(RecurrenceUnit.WEEKLY.value))
        assertEquals("FREQ=MONTHLY", IcsExporter.rrule(RecurrenceUnit.MONTHLY.value))
        assertEquals(
            "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
            IcsExporter.rrule(RecurrenceUnit.WEEKDAYS.value),
        )
        assertEquals("FREQ=WEEKLY;INTERVAL=2", IcsExporter.rrule(RecurrenceUnit.BIWEEKLY.value))
        assertEquals("FREQ=YEARLY", IcsExporter.rrule(RecurrenceUnit.YEARLY.value))
    }

    @Test
    fun `trigger formats days and minutes`() {
        assertEquals("-P1D", IcsExporter.trigger(1440))
        assertEquals("-P2D", IcsExporter.trigger(2880))
        assertEquals("-PT60M", IcsExporter.trigger(60))
        assertEquals("-PT15M", IcsExporter.trigger(15))
    }

    @Test
    fun `escape handles special characters`() {
        assertEquals("a\\, b\\; c\\\\d\\ne", IcsExporter.escape("a, b; c\\d\r\ne"))
    }

    @Test
    fun `folding respects 75 octets and is reversible`() {
        val longLine = "SUMMARY:" + "Привет, мир! ".repeat(20)
        val folded = IcsExporter.fold(longLine)

        val physicalLines = folded.split("\r\n")
        assertTrue(physicalLines.size > 1)
        physicalLines.forEach { line ->
            assertTrue(
                "Строка длиннее 75 октетов: ${line.toByteArray(Charsets.UTF_8).size}",
                line.toByteArray(Charsets.UTF_8).size <= 75,
            )
        }
        physicalLines.drop(1).forEach { line -> assertTrue(line.startsWith(" ")) }
        val unfolded = physicalLines.first() + physicalLines.drop(1).joinToString("") { it.drop(1) }
        assertEquals(longLine, unfolded)
    }
}
