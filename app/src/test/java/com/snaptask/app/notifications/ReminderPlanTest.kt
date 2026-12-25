package com.snaptask.app.notifications

import com.snaptask.app.data.local.TaskEntity
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderPlanTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val day = LocalDate.of(2026, 12, 25)
    private fun at(hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private val task = TaskEntity(id = 7, title = "Занятие", dueAt = at(10), escalationMinutes = 5)

    @Test
    fun `a later signal suppresses late duplicates but not upcoming reminders`() {
        val lead = Delivery(at(10)).delivered(2)
        assertTrue(lead.skip(1))
        assertTrue(lead.skip(2))
        assertFalse(lead.skip(3))
        assertFalse(lead.skip(0))
        val due = lead.delivered(0)
        assertTrue((0..3).all(due::skip))
    }

    @Test
    fun `escalation stops after six alerts or a task change`() {
        val ref = ReminderRef(task.id, at(10))
        assertNull(FollowUp.repeat(ref.copy(slot = 1), at(10), 5))
        assertNull(FollowUp.repeat(ref, at(10), 5, number = 7))
        val last = requireNotNull(FollowUp.repeat(ref, at(11), 5, number = 6))
        assertEquals(at(11) + 300_000, last.at)
        assertEquals(last, FollowUp.decode(task.id, last.encode()))
        assertTrue(last.validFor(task))
        assertFalse(last.validFor(task.copy(dueAt = at(12))))
        assertFalse(last.validFor(task.copy(escalationMinutes = 0)))
        assertFalse(last.validFor(task.copy(isCompleted = true)))
        assertFalse(last.validFor(task.copy(deletedAt = at(11))))
    }

    @Test
    fun `diagnostic series schedules exactly ten signals from actual delivery`() {
        assertNull(ReminderTestRun(0, 1, 1).next(0))
        var run = ReminderTestRun(ReminderTestRun.FIRST_DELAY_MS, 1, ReminderTestRun.SERIES_SIZE)
        assertEquals(10_000L, run.at)
        for (index in 2..10) {
            val delivered = run.at + 15_000
            run = requireNotNull(run.next(delivered))
            assertEquals(index, run.index)
            assertEquals(delivered + 60_000, run.at)
        }
        assertNull(run.next(run.at))
    }

    @Test
    fun `morning plan cannot replay on clock rollback or after noon`() {
        val plan = ReminderOptions(morning = true)
        assertNull(ReminderOptions().nextMorning(at(8), zone, null))
        assertEquals(at(9), plan.nextMorning(at(8), zone, null))
        assertTrue(plan.morningDue(at(9), at(11), zone, null))
        assertFalse(plan.morningDue(at(9), at(11), zone, day))
        assertFalse(plan.morningDue(at(9), at(12), zone, null))
        assertTrue(requireNotNull(plan.nextMorning(at(8), zone, day)) > at(23))
    }

    @Test
    fun `summary uses local dates and pinned task only looks ahead`() {
        val next = task.copy(id = 8, title = "Экзамен", dueAt = at(16))
        val tasks = listOf(
            next, task, task.copy(isCompleted = true), task.copy(deletedAt = at(8)),
            task.copy(dueAt = null), task.copy(dueAt = at(0) - 1),
        )
        val summary = requireNotNull(todaySummary(tasks, at(12), zone))
        assertEquals(listOf("10:00 — Занятие", "16:00 — Экзамен"), summary.lines)
        assertEquals(next, nearestTask(tasks, at(12)))
        assertNull(nearestTask(tasks, at(17)))
        assertNull(todaySummary(emptyList(), at(12), zone))
    }
}
