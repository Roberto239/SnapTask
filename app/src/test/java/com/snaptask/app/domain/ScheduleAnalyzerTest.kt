package com.snaptask.app.domain

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.data.local.TaskWithCategory
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleAnalyzerTest {

    private val now = LocalDateTime.of(2026, 12, 14, 10, 0)

    @Test
    fun `analyze reports overdue tasks`() {
        val tasks = listOf(
            task(id = 1, dueAt = millis(2026, 12, 13, 9, 0)),
            task(id = 2, dueAt = millis(2026, 12, 16, 9, 0)),
        )

        val analysis = ScheduleAnalyzer.analyze(tasks, now = now)

        assertEquals(1, analysis.overdueCount)
        assertTrue(analysis.hasOverdue)
        assertFalse(analysis.isBalanced)
    }

    @Test
    fun `analyze finds busiest day in the next week`() {
        val tasks = listOf(
            task(id = 1, dueAt = millis(2026, 12, 15, 9, 0)),
            task(id = 2, dueAt = millis(2026, 12, 15, 18, 0)),
            task(id = 3, dueAt = millis(2026, 12, 16, 9, 0)),
        )

        val analysis = ScheduleAnalyzer.analyze(tasks, now = now)

        assertEquals(3, analysis.nextWeekCount)
        assertEquals(2, analysis.busiestCount)
        assertEquals(java.time.LocalDate.of(2026, 12, 15), analysis.busiestDate)
    }

    @Test
    fun `analyze ignores completed and deleted tasks`() {
        val tasks = listOf(
            task(id = 1, dueAt = millis(2026, 12, 15, 9, 0), isCompleted = true),
            task(id = 2, dueAt = millis(2026, 12, 15, 9, 0), deletedAt = 1),
        )

        val analysis = ScheduleAnalyzer.analyze(tasks, now = now)

        assertEquals(0, analysis.nextWeekCount)
        assertTrue(analysis.isBalanced)
    }

    private fun millis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(DateUtils.zone)
        .toInstant()
        .toEpochMilli()

    private fun task(
        id: Long,
        dueAt: Long? = null,
        isCompleted: Boolean = false,
        deletedAt: Long? = null,
    ) = TaskWithCategory(
        task = TaskEntity(
            id = id,
            title = "Задача $id",
            dueAt = dueAt,
            isCompleted = isCompleted,
            deletedAt = deletedAt,
        ),
    )
}
