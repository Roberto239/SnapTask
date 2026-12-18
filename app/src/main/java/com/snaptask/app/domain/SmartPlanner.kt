package com.snaptask.app.domain

import com.snaptask.app.data.local.TaskWithCategory
import java.time.LocalDateTime

data class PlanSuggestion(
    val taskId: Long,
    val title: String,
    val start: LocalDateTime,
    val dueAtMillis: Long,
)

/**
 * Раскладывает задачи без срока по свободным слотам.
 * Сначала идут высокоприоритетные и более старые задачи.
 */
object SmartPlanner {

    private val SLOT_HOURS = listOf(9, 11, 13, 15, 17, 19)

    fun suggest(
        tasks: List<TaskWithCategory>,
        now: LocalDateTime = LocalDateTime.now(),
        maxSuggestions: Int = 5,
    ): List<PlanSuggestion> {
        val pending = tasks
            .asSequence()
            .filter { it.task.deletedAt == null && !it.task.isCompleted && it.task.dueAt == null }
            .sortedWith(
                compareByDescending<TaskWithCategory> { it.task.priority }
                    .thenBy { it.task.createdAt },
            )
            .take(maxSuggestions)
            .toList()
        if (pending.isEmpty()) return emptyList()

        val slots = slots(now)
        return pending.mapIndexed { index, item ->
            val start = slots[index]
            PlanSuggestion(
                taskId = item.task.id,
                title = item.task.title,
                start = start,
                dueAtMillis = start.atZone(DateUtils.zone).toInstant().toEpochMilli(),
            )
        }
    }

    private fun slots(now: LocalDateTime): List<LocalDateTime> {
        val result = ArrayList<LocalDateTime>(SLOT_HOURS.size * 2)
        val today = now.toLocalDate()
        SLOT_HOURS.forEach { hour ->
            val slot = today.atTime(hour, 0)
            if (slot.isAfter(now.plusMinutes(30))) result += slot
        }
        val tomorrow = today.plusDays(1)
        SLOT_HOURS.forEach { hour ->
            result += tomorrow.atTime(hour, 0)
        }
        return result
    }
}
