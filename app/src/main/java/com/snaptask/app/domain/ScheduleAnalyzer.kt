package com.snaptask.app.domain

import com.snaptask.app.data.local.TaskWithCategory
import java.time.LocalDate
import java.time.LocalDateTime

data class ScheduleAnalysis(
    val overdueCount: Int = 0,
    val nextWeekCount: Int = 0,
    val busiestDate: LocalDate? = null,
    val busiestCount: Int = 0,
) {
    val hasOverdue: Boolean get() = overdueCount > 0
    val isBalanced: Boolean get() = !hasOverdue && busiestCount < 4
}

object ScheduleAnalyzer {

    fun analyze(
        tasks: List<TaskWithCategory>,
        now: LocalDateTime = LocalDateTime.now(),
        days: Long = 7,
    ): ScheduleAnalysis {
        val active = tasks.filter { it.task.deletedAt == null && !it.task.isCompleted }
        val overdue = active.count { task ->
            val due = task.task.dueAt ?: return@count false
            due < now.atZone(DateUtils.zone).toInstant().toEpochMilli()
        }

        val end = now.toLocalDate().plusDays(days)
        val byDate = active
            .mapNotNull { it.task.dueAt }
            .map { DateUtils.toLocalDate(it) }
            .filter { !it.isBefore(now.toLocalDate()) && it.isBefore(end) }
            .groupingBy { it }
            .eachCount()

        val busiest = byDate.maxByOrNull { it.value }
        return ScheduleAnalysis(
            overdueCount = overdue,
            nextWeekCount = byDate.values.sum(),
            busiestDate = busiest?.key,
            busiestCount = busiest?.value ?: 0,
        )
    }
}
