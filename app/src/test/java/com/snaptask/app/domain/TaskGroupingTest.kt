package com.snaptask.app.domain

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.data.local.TaskWithCategory
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskGroupingTest {

    private val today = LocalDate.of(2026, 12, 13)

    private fun task(
        id: Long,
        title: String,
        due: LocalDate? = null,
        completed: Boolean = false,
        priority: Int = 1,
        notes: String = "",
        recognizedText: String = "",
        completedAt: Long? = null,
        deletedAt: Long? = null,
    ): TaskWithCategory = TaskWithCategory(
        task = TaskEntity(
            id = id,
            title = title,
            notes = notes,
            recognizedText = recognizedText,
            priority = priority,
            isCompleted = completed,
            completedAt = completedAt,
            deletedAt = deletedAt,
            dueAt = due?.let { date ->
                date.atTime(12, 0)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            },
        ),
    )

    @Test
    fun `active tasks are split into date groups`() {
        val tasks = listOf(
            task(1, "Просроченная", due = today.minusDays(1)),
            task(2, "Сегодня", due = today),
            task(3, "Завтра", due = today.plusDays(1)),
            task(4, "Позже", due = today.plusDays(5)),
            task(5, "Без срока"),
            task(6, "Выполненная", due = today, completed = true),
        )

        val groups = TaskGrouping.filterAndGroup(tasks, TaskFilter.ALL, query = "", today = today)

        assertEquals(
            listOf("Просрочено", "Сегодня", "Завтра", "Позже", "Без срока"),
            groups.map { it.title },
        )
        assertEquals(listOf(1L), groups[0].tasks.map { it.task.id })
        assertEquals(listOf(2L), groups[1].tasks.map { it.task.id })
        assertEquals(listOf(3L), groups[2].tasks.map { it.task.id })
        assertEquals(listOf(4L), groups[3].tasks.map { it.task.id })
        assertEquals(listOf(5L), groups[4].tasks.map { it.task.id })
    }

    @Test
    fun `search matches title notes and recognized text`() {
        val tasks = listOf(
            task(1, "Купить хлеб"),
            task(2, "Список дел", notes = "Купить молоко"),
            task(3, "Фото чека", recognizedText = "Магазин Пятёрочка"),
        )

        val byTitle = TaskGrouping.filterAndGroup(tasks, TaskFilter.ALL, "хлеб", today)
        assertEquals(listOf(1L), byTitle.flatMap { it.tasks }.map { it.task.id })

        val byNotes = TaskGrouping.filterAndGroup(tasks, TaskFilter.ALL, "молоко", today)
        assertEquals(listOf(2L), byNotes.flatMap { it.tasks }.map { it.task.id })

        val byRecognized = TaskGrouping.filterAndGroup(tasks, TaskFilter.ALL, "пятёрочка", today)
        assertEquals(listOf(3L), byRecognized.flatMap { it.tasks }.map { it.task.id })
    }

    @Test
    fun `completed filter returns only completed newest first`() {
        val tasks = listOf(
            task(1, "Активная"),
            task(2, "Старая", completed = true, completedAt = 100L),
            task(3, "Новая", completed = true, completedAt = 200L),
        )

        val groups = TaskGrouping.filterAndGroup(tasks, TaskFilter.COMPLETED, "", today)

        assertEquals(1, groups.size)
        assertEquals(listOf(3L, 2L), groups.first().tasks.map { it.task.id })
    }

    @Test
    fun `today and overdue filters ignore completed tasks`() {
        val tasks = listOf(
            task(1, "Сегодня", due = today),
            task(2, "Сегодня выполнена", due = today, completed = true),
            task(3, "Вчера", due = today.minusDays(1)),
            task(4, "Вчера выполнена", due = today.minusDays(1), completed = true),
        )

        val todayGroups = TaskGrouping.filterAndGroup(tasks, TaskFilter.TODAY, "", today)
        assertEquals(listOf(1L), todayGroups.flatMap { it.tasks }.map { it.task.id })

        val overdueGroups = TaskGrouping.filterAndGroup(tasks, TaskFilter.OVERDUE, "", today)
        assertEquals(listOf(3L), overdueGroups.flatMap { it.tasks }.map { it.task.id })
    }

    @Test
    fun `tasks on same date are sorted by priority`() {
        val tasks = listOf(
            task(1, "Обычная", due = today, priority = 1),
            task(2, "Срочная", due = today, priority = 3),
            task(3, "Низкая", due = today, priority = 0),
        )

        val groups = TaskGrouping.filterAndGroup(tasks, TaskFilter.TODAY, "", today)

        assertEquals(listOf(2L, 1L, 3L), groups.first().tasks.map { it.task.id })
    }

    @Test
    fun `empty query with unmatched search returns no groups`() {
        val groups = TaskGrouping.filterAndGroup(
            listOf(task(1, "Задача")),
            TaskFilter.ALL,
            "несуществующий текст",
            today,
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `deleted tasks are excluded from active groups and can be restored`() {
        val tasks = listOf(
            task(1, "Активная", due = today),
            task(2, "Удалённая старая", due = today, deletedAt = 100L),
            task(3, "Удалённая новая", notes = "корзина", deletedAt = 200L),
        )

        val activeGroups = TaskGrouping.filterAndGroup(tasks, TaskFilter.ALL, "", today)
        assertEquals(listOf(1L), activeGroups.flatMap { it.tasks }.map { it.task.id })

        val trashGroups = TaskGrouping.deletedGroups(tasks, "")
        assertEquals("Удалённые", trashGroups.single().title)
        assertEquals(listOf(3L, 2L), trashGroups.single().tasks.map { it.task.id })

        val searchGroups = TaskGrouping.deletedGroups(tasks, "корзина")
        assertEquals(listOf(3L), searchGroups.single().tasks.map { it.task.id })
    }
}
