package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEditParserTest {

    private val today = LocalDate.of(2026, 12, 15)

    @Test
    fun `moves task to tomorrow at ten`() {
        val command = VoiceEditParser.parse("перенеси на завтра в 10", today)

        assertEquals(LocalDate.of(2026, 12, 16), command?.date)
        assertEquals(LocalTime.of(10, 0), command?.time)
        assertNull(command?.recurrence)
        assertNull(command?.title)
    }

    @Test
    fun `moves task to explicit date and time`() {
        val command = VoiceEditParser.parse("перенеси на 20 декабря в 15:30", today)

        assertEquals(LocalDate.of(2026, 12, 20), command?.date)
        assertEquals(LocalTime.of(15, 30), command?.time)
    }

    @Test
    fun `changes time only`() {
        val command = VoiceEditParser.parse("напомни в 18:00", today)

        assertNull(command?.date)
        assertEquals(LocalTime.of(18, 0), command?.time)
        assertTrue(command?.hasChanges == true)
    }

    @Test
    fun `sets all new recurrence kinds`() {
        val weekdays = VoiceEditParser.parse("повторяй по будням", today)
        assertEquals(RecurrenceUnit.WEEKDAYS, weekdays?.recurrence)
        assertNull(weekdays?.date)

        val biweekly = VoiceEditParser.parse("повторяй каждые 2 недели", today)
        assertEquals(RecurrenceUnit.BIWEEKLY, biweekly?.recurrence)

        val yearly = VoiceEditParser.parse("сделай ежегодно", today)
        assertEquals(RecurrenceUnit.YEARLY, yearly?.recurrence)

        val bare = VoiceEditParser.parse("по будням", today)
        assertEquals(RecurrenceUnit.WEEKDAYS, bare?.recurrence)
    }

    @Test
    fun `clears recurrence`() {
        assertTrue(VoiceEditParser.parse("убери повторение", today)?.clearRecurrence == true)
        assertTrue(VoiceEditParser.parse("не повторяй", today)?.clearRecurrence == true)
        assertTrue(VoiceEditParser.parse("без повтора", today)?.clearRecurrence == true)
    }

    @Test
    fun `adds and removes reminder offsets`() {
        assertEquals(60, VoiceEditParser.parse("напомни за час до", today)?.addOffsetMinutes)
        assertEquals(
            15,
            VoiceEditParser.parse("напомни за пятнадцать минут до", today)?.addOffsetMinutes,
        )
        assertEquals(120, VoiceEditParser.parse("напомни за 2 часа до", today)?.addOffsetMinutes)
        assertEquals(1440, VoiceEditParser.parse("напомни за день до", today)?.addOffsetMinutes)
        assertEquals(30, VoiceEditParser.parse("напомни за полчаса до", today)?.addOffsetMinutes)
        assertEquals(
            2 * 7 * 24 * 60,
            VoiceEditParser.parse("напомни за 2 недели до", today)?.addOffsetMinutes,
        )

        assertEquals(
            60,
            VoiceEditParser.parse("убери напоминание за час до", today)?.removeOffsetMinutes,
        )
    }

    @Test
    fun `clears all extra reminders`() {
        assertTrue(
            VoiceEditParser.parse("убери все дополнительные напоминания", today)
                ?.clearOffsets == true,
        )
        assertTrue(VoiceEditParser.parse("без напоминаний", today)?.clearOffsets == true)
    }

    @Test
    fun `renames task`() {
        assertEquals("Купить хлеб", VoiceEditParser.parse("переименуй в Купить хлеб", today)?.title)
        assertEquals(
            "Позвонить маме",
            VoiceEditParser.parse("переименуй задачу в позвонить маме", today)?.title,
        )
        assertEquals(
            "Сдать отчёт",
            VoiceEditParser.parse("измени название на Сдать отчёт", today)?.title,
        )
    }

    @Test
    fun `combines move and extra reminder in one command`() {
        val command = VoiceEditParser.parse("перенеси на завтра в 10 и напомни за час до", today)

        assertEquals(LocalDate.of(2026, 12, 16), command?.date)
        assertEquals(LocalTime.of(10, 0), command?.time)
        assertEquals(60, command?.addOffsetMinutes)
    }

    @Test
    fun `regular task phrases are not treated as edit commands`() {
        assertNull(VoiceEditParser.parse("позвонить маме завтра в 10", today))
        assertNull(VoiceEditParser.parse("купить молоко", today))
        assertNull(VoiceEditParser.parse("", today))
    }

    @Test
    fun `normalized spoken command is recognized`() {
        val normalized = SpokenTextNormalizer.normalize("перенеси на завтра на десять утра")
        val command = VoiceEditParser.parse(normalized, today)

        assertEquals(LocalDate.of(2026, 12, 16), command?.date)
        assertEquals(LocalTime.of(10, 0), command?.time)
        assertFalse(command?.hasChanges == false)
    }
}
