package com.snaptask.app.domain

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderScheduleTest {

    private val zone: ZoneId = DateUtils.zone

    private fun epoch(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 9,
        minute: Int = 0,
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun `daily recurrence moves to the next day after missed occurrences`() {
        val due = epoch(2026, 1, 1)
        val now = epoch(2026, 1, 3, 10)

        val next = ReminderSchedule.nextOccurrence(due, RecurrenceUnit.DAILY, now)

        assertEquals(epoch(2026, 1, 4), next)
    }

    @Test
    fun `weekly recurrence preserves weekday and time`() {
        val due = epoch(2026, 1, 1, 18, 30)
        val now = epoch(2026, 1, 3, 10)

        val next = ReminderSchedule.nextOccurrence(due, RecurrenceUnit.WEEKLY, now)

        assertEquals(epoch(2026, 1, 8, 18, 30), next)
    }

    @Test
    fun `monthly recurrence clamps the last day of a short month`() {
        val due = epoch(2026, 1, 31)
        val now = epoch(2026, 1, 31, 10)

        val next = ReminderSchedule.nextOccurrence(due, RecurrenceUnit.MONTHLY, now)

        assertEquals(epoch(2026, 2, 28), next)
    }

    @Test
    fun `task without recurrence has no next occurrence`() {
        val due = epoch(2026, 1, 1)
        val now = epoch(2026, 1, 2)

        assertNull(ReminderSchedule.nextOccurrence(due, RecurrenceUnit.NONE, now))
    }

    @Test
    fun `future due time is used as is`() {
        val now = epoch(2026, 1, 1, 10)
        val due = epoch(2026, 1, 1, 12)

        assertEquals(due, ReminderSchedule.triggerAt(due, now))
    }

    @Test
    fun `overdue due time is shifted to the nearest allowed moment`() {
        val now = epoch(2026, 1, 1, 10)
        val due = epoch(2026, 1, 1, 9)

        assertEquals(
            now + ReminderSchedule.MIN_TRIGGER_DELAY_MS,
            ReminderSchedule.triggerAt(due, now),
        )
    }

    @Test
    fun `shouldSchedule ignores completed deleted and past tasks`() {
        val now = epoch(2026, 1, 1, 10)
        val future = epoch(2026, 1, 1, 12)

        assertTrue(ReminderSchedule.shouldSchedule(future, false, false, now))
        assertFalse(ReminderSchedule.shouldSchedule(future, true, false, now))
        assertFalse(ReminderSchedule.shouldSchedule(future, false, true, now))
        assertFalse(ReminderSchedule.shouldSchedule(null, false, false, now))
        assertFalse(ReminderSchedule.shouldSchedule(now, false, false, now))
    }

    // 15 декабря 2026 — вторник, 18 декабря — пятница, 21 декабря — понедельник.
    @Test
    fun `weekdays recurrence skips saturday and sunday`() {
        val friday = epoch(2026, 12, 18, 9)
        val now = epoch(2026, 12, 18, 10)

        assertEquals(
            epoch(2026, 12, 21, 9),
            ReminderSchedule.nextOccurrence(friday, RecurrenceUnit.WEEKDAYS, now),
        )
        assertEquals(
            epoch(2026, 12, 21, 9),
            ReminderSchedule.nextOccurrenceAfter(epoch(2026, 12, 19, 9), RecurrenceUnit.WEEKDAYS),
        )
        assertEquals(
            epoch(2026, 12, 22, 9),
            ReminderSchedule.nextOccurrenceAfter(epoch(2026, 12, 21, 9), RecurrenceUnit.WEEKDAYS),
        )
    }

    @Test
    fun `first weekday on or after moves weekend to monday`() {
        assertEquals(
            java.time.LocalDate.of(2026, 12, 21),
            ReminderSchedule.firstWeekdayOnOrAfter(java.time.LocalDate.of(2026, 12, 19)),
        )
        assertEquals(
            java.time.LocalDate.of(2026, 12, 21),
            ReminderSchedule.firstWeekdayOnOrAfter(java.time.LocalDate.of(2026, 12, 20)),
        )
        assertEquals(
            java.time.LocalDate.of(2026, 12, 15),
            ReminderSchedule.firstWeekdayOnOrAfter(java.time.LocalDate.of(2026, 12, 15)),
        )
    }

    @Test
    fun `biweekly recurrence advances by fourteen days`() {
        val due = epoch(2026, 12, 15, 8)
        val now = epoch(2026, 12, 16, 10)

        assertEquals(
            epoch(2026, 12, 29, 8),
            ReminderSchedule.nextOccurrence(due, RecurrenceUnit.BIWEEKLY, now),
        )
        assertEquals(
            epoch(2026, 12, 29, 8),
            ReminderSchedule.nextOccurrenceAfter(due, RecurrenceUnit.BIWEEKLY),
        )
    }

    @Test
    fun `yearly recurrence keeps day and month and clamps leap day`() {
        val due = epoch(2026, 5, 9, 10)
        val now = epoch(2026, 12, 15, 10)

        assertEquals(
            epoch(2027, 5, 9, 10),
            ReminderSchedule.nextOccurrence(due, RecurrenceUnit.YEARLY, now),
        )
        val leap = epoch(2028, 2, 29, 10)
        val next = ReminderSchedule.nextOccurrenceAfter(leap, RecurrenceUnit.YEARLY)
        assertEquals(java.time.LocalDate.of(2029, 2, 28), DateUtils.toLocalDate(next))
    }

    @Test
    fun `leap birthday recovers its anchor on the next leap year including after reboot`() {
        val leap = epoch(2028, 2, 29, 11, 45)
        val expected = epoch(2032, 2, 29, 11, 45)
        var due = leap
        for (year in 2029..2031) {
            due = requireNotNull(ReminderSchedule.nextOccurrence(due, RecurrenceUnit.YEARLY, due, yearAnchor = 229))
            assertEquals(epoch(year, 2, 28, 11, 45), due)
        }
        assertEquals(
            expected,
            ReminderSchedule.nextOccurrenceSkippingCurrent(due, RecurrenceUnit.YEARLY, due - 1, expected, 229),
        )
        assertEquals(expected, ReminderSchedule.nextOccurrence(leap, RecurrenceUnit.YEARLY, due))
        assertEquals(expected, ReminderSchedule.nextOccurrence(leap, RecurrenceUnit.YEARLY, due, yearAnchor = 230))
        assertNull(ReminderSchedule.nextOccurrence(due, RecurrenceUnit.YEARLY, due, expected - 1, 229))
        assertEquals(
            epoch(2032, 2, 28, 11, 45),
            ReminderSchedule.nextOccurrence(due, RecurrenceUnit.YEARLY, due, yearAnchor = 228),
        )
    }

    @Test
    fun `inclusive end works before at and after last occurrence for every recurrence`() {
        val due = epoch(2026, 12, 18)
        RecurrenceUnit.entries.filterNot { it == RecurrenceUnit.NONE }.forEach { unit ->
            val last = ReminderSchedule.nextOccurrenceAfter(due, unit)
            assertEquals(due, ReminderSchedule.nextOccurrence(due, unit, due - 1, due))
            assertNull(ReminderSchedule.nextOccurrence(due, unit, due - 2, due - 1))
            assertEquals(last, ReminderSchedule.nextOccurrence(due, unit, due, last))
            assertNull(ReminderSchedule.nextOccurrence(due, unit, due, last - 1))
            assertEquals(last, ReminderSchedule.nextOccurrenceSkippingCurrent(due, unit, due - 1, last))
            assertNull(ReminderSchedule.nextOccurrenceSkippingCurrent(last, unit, due, last))
            assertNull(ReminderSchedule.nextOccurrence(due, unit, last, last))
        }
    }

    @Test
    fun `catch up is not capped at ten thousand days and handles overflow`() {
        val due = epoch(1980, 1, 1)
        val now = epoch(2026, 12, 18, 12)
        assertEquals(epoch(2026, 12, 19), ReminderSchedule.nextOccurrence(due, RecurrenceUnit.DAILY, now))
        assertEquals(epoch(2026, 12, 21), ReminderSchedule.nextOccurrence(due, RecurrenceUnit.WEEKDAYS, now))
        assertNull(ReminderSchedule.nextOccurrence(Long.MAX_VALUE, RecurrenceUnit.DAILY, Long.MAX_VALUE))
    }

    @Test
    fun `skipping current occurrence moves to the following one even before due`() {
        val due = epoch(2026, 12, 15, 9)

        assertEquals(
            epoch(2026, 12, 22, 9),
            ReminderSchedule.nextOccurrenceSkippingCurrent(
                dueAt = due,
                recurrence = RecurrenceUnit.WEEKLY,
                now = epoch(2026, 12, 15, 8),
            ),
        )
        assertEquals(
            epoch(2026, 12, 16, 9),
            ReminderSchedule.nextOccurrenceSkippingCurrent(
                dueAt = due,
                recurrence = RecurrenceUnit.WEEKDAYS,
                now = epoch(2026, 12, 15, 8),
            ),
        )
        assertNull(
            ReminderSchedule.nextOccurrenceSkippingCurrent(due, RecurrenceUnit.NONE, due),
        )
    }

    @Test
    fun `reminder offsets parse format and schedule at most three`() {
        assertEquals(setOf(60, 15), ReminderOffsets.parse(" 15, 60,abc,0,60,-5 "))
        assertEquals("1440,60,15", ReminderOffsets.format(setOf(15, 1440, 60)))
        assertEquals(
            listOf(1440, 60, 15),
            ReminderOffsets.scheduled(setOf(15, 60, 1440, 5)),
        )
        assertTrue(ReminderOffsets.parse("").isEmpty())
        assertEquals("За 1 день", ReminderOffsets.label(1440))
        assertEquals("за 1 час", ReminderOffsets.labelLower(60))
        assertEquals("За 2 ч.", ReminderOffsets.label(120))
        assertEquals("За 30 мин.", ReminderOffsets.label(30))
        assertEquals("За 2 дн.", ReminderOffsets.label(2880))
        assertEquals(epoch(2026, 12, 15, 8), ReminderOffsets.triggerAt(epoch(2026, 12, 15, 9), 60))
    }

    @Test
    fun `triggersFor returns main reminder and extra slots ordered by lead`() {
        val due = epoch(2026, 12, 15, 12)

        val triggers = ReminderSchedule.triggersFor(due, setOf(15, 60, 1440))

        assertEquals(4, triggers.size)
        assertEquals(PlannedReminder(0, 0, due), triggers[0])
        assertEquals(PlannedReminder(1, 1440, epoch(2026, 12, 14, 12)), triggers[1])
        assertEquals(PlannedReminder(2, 60, epoch(2026, 12, 15, 11)), triggers[2])
        assertEquals(PlannedReminder(3, 15, epoch(2026, 12, 15, 11, 45)), triggers[3])
        assertEquals(listOf(PlannedReminder(0, 0, due)), ReminderSchedule.triggersFor(due, emptySet()))
    }

    @Test
    fun `snooze presets calculate target moments`() {
        val morning = epoch(2026, 12, 15, 10)
        val lateEvening = epoch(2026, 12, 15, 20)

        assertEquals(morning + 10 * 60_000L, ReminderSchedule.snoozeTarget(SnoozePreset.TEN_MINUTES, morning))
        assertEquals(morning + 15 * 60_000L, ReminderSchedule.snoozeTarget(SnoozePreset.FIFTEEN_MINUTES, morning))
        assertEquals(morning + 60 * 60_000L, ReminderSchedule.snoozeTarget(SnoozePreset.ONE_HOUR, morning))
        assertEquals(
            epoch(2026, 12, 15, 19),
            ReminderSchedule.snoozeTarget(SnoozePreset.EVENING, morning),
        )
        assertEquals(
            epoch(2026, 12, 16, 19),
            ReminderSchedule.snoozeTarget(SnoozePreset.EVENING, lateEvening),
        )
        assertEquals(
            epoch(2026, 12, 16, 19),
            ReminderSchedule.snoozeTarget(SnoozePreset.EVENING, epoch(2026, 12, 15, 19)),
        )
        assertEquals(
            epoch(2026, 12, 16, 9),
            ReminderSchedule.snoozeTarget(SnoozePreset.TOMORROW_MORNING, morning),
        )
    }

    @Test
    fun `recurrence values round trip and have readable summaries`() {
        RecurrenceUnit.entries.forEach { unit ->
            assertEquals(unit, RecurrenceUnit.fromValue(unit.value))
        }
        assertEquals(RecurrenceUnit.NONE, RecurrenceUnit.fromValue(99))

        val tuesday = java.time.LocalDate.of(2026, 12, 15)
        assertEquals("По будням, пн–пт", RecurrenceUnit.WEEKDAYS.summary(tuesday))
        assertEquals("Каждую неделю, по вторникам", RecurrenceUnit.WEEKLY.summary(tuesday))
        assertEquals("Каждого 15 числа", RecurrenceUnit.MONTHLY.summary(tuesday))
        assertEquals("Каждые 2 недели, по вторникам", RecurrenceUnit.BIWEEKLY.summary(tuesday))
        assertEquals("Каждый год, 15 декабря", RecurrenceUnit.YEARLY.summary(tuesday))
        assertEquals("Каждый день", RecurrenceUnit.DAILY.summary(null))
        assertEquals("Каждую неделю", RecurrenceUnit.WEEKLY.summary(null))
        assertNull(RecurrenceUnit.NONE.summary(tuesday))
    }
}
