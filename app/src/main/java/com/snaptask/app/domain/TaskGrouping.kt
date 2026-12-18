package com.snaptask.app.domain

import com.snaptask.app.data.local.TaskWithCategory
import java.time.LocalDate

data class TaskGroup(
    val title: String,
    val tasks: List<TaskWithCategory>,
)

object TaskGrouping {

    fun filterAndGroup(
        tasks: List<TaskWithCategory>,
        filter: TaskFilter,
        query: String,
        today: LocalDate = LocalDate.now(),
    ): List<TaskGroup> {
        val searched = search(tasks.filter { it.task.deletedAt == null }, query)

        return when (filter) {
            TaskFilter.COMPLETED -> listOfNotNull(
                groupOf(
                    "Выполненные",
                    searched.filter { it.task.isCompleted }
                        .sortedByDescending { it.task.completedAt ?: it.task.updatedAt },
                ),
            )

            TaskFilter.TODAY -> {
                val dueToday = searched.filter { item ->
                    !item.task.isCompleted &&
                        item.task.dueAt?.let { DateUtils.toLocalDate(it) } == today
                }
                listOfNotNull(groupOf("Сегодня", sort(dueToday)))
            }

            TaskFilter.OVERDUE -> {
                val overdue = searched.filter { item ->
                    !item.task.isCompleted &&
                        item.task.dueAt?.let { DateUtils.toLocalDate(it) < today } == true
                }
                listOfNotNull(groupOf("Просрочено", sort(overdue)))
            }

            TaskFilter.ALL -> activeGroups(searched, today)

            TaskFilter.DELETED -> emptyList()
        }
    }

    fun deletedGroups(
        tasks: List<TaskWithCategory>,
        query: String,
    ): List<TaskGroup> {
        val searched = search(tasks.filter { it.task.deletedAt != null }, query)
            .sortedByDescending { it.task.deletedAt ?: it.task.updatedAt }
        return listOfNotNull(groupOf("Удалённые", searched))
    }

    private fun search(tasks: List<TaskWithCategory>, query: String): List<TaskWithCategory> {
        val normalizedQuery = query.trim()
        return if (normalizedQuery.isEmpty()) {
            tasks
        } else {
            tasks.filter { item ->
                item.task.title.contains(normalizedQuery, ignoreCase = true) ||
                    item.task.notes.contains(normalizedQuery, ignoreCase = true) ||
                    item.task.recognizedText.contains(normalizedQuery, ignoreCase = true)
            }
        }
    }

    private fun activeGroups(tasks: List<TaskWithCategory>, today: LocalDate): List<TaskGroup> {
        val active = tasks.filter { !it.task.isCompleted }

        fun dueDate(item: TaskWithCategory): LocalDate? =
            item.task.dueAt?.let { DateUtils.toLocalDate(it) }

        val overdue = active.filter { dueDate(it)?.isBefore(today) == true }
        val todayTasks = active.filter { dueDate(it) == today }
        val tomorrow = active.filter { dueDate(it) == today.plusDays(1) }
        val later = active.filter { date ->
            val due = dueDate(date)
            due != null && due.isAfter(today.plusDays(1))
        }
        val noDue = active.filter { it.task.dueAt == null }

        return listOf(
            "Просрочено" to overdue,
            "Сегодня" to todayTasks,
            "Завтра" to tomorrow,
            "Позже" to later,
            "Без срока" to noDue,
        ).mapNotNull { (title, groupTasks) -> groupOf(title, sort(groupTasks)) }
    }

    fun sort(tasks: List<TaskWithCategory>): List<TaskWithCategory> =
        tasks.sortedWith(
            compareBy(
                { it.task.dueAt == null },
                { it.task.dueAt ?: Long.MAX_VALUE },
                { -it.task.priority },
                { -it.task.createdAt },
            ),
        )

    private fun groupOf(title: String, tasks: List<TaskWithCategory>): TaskGroup? =
        if (tasks.isEmpty()) null else TaskGroup(title, tasks)
}
