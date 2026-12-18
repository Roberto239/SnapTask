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
}
