package com.snaptask.app.domain

import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.data.local.TaskWithCategory
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPlannerTest {

    private val now = LocalDateTime.of(2026, 12, 14, 10, 0)

    @Test
    fun `suggest places unscheduled tasks into free slots`() {
        val tasks = listOf(
            task(id = 1, title = "Позвонить", priority = 1, createdAt = 1_000),
            task(id = 2, title = "Купить молоко", priority = 2, createdAt = 2_000),
        )

        val suggestions = SmartPlanner.suggest(tasks, now = now)

        assertEquals(2, suggestions.size)
        assertEquals("Купить молоко", suggestions[0].title)
        assertEquals(now.toLocalDate().atTime(11, 0), suggestions[0].start)
        assertEquals("Позвонить", suggestions[1].title)
        assertEquals(now.toLocalDate().atTime(13, 0), suggestions[1].start)
    }

    @Test
    fun `suggest skips completed and scheduled tasks`() {
        val tasks = listOf(
            task(id = 1, title = "Готово", isCompleted = true),
            task(id = 2, title = "Со сроком", dueAt = 123),
            task(id = 3, title = "Без срока"),
        )

        val suggestions = SmartPlanner.suggest(tasks, now = now)

        assertEquals(1, suggestions.size)
        assertEquals("Без срока", suggestions.single().title)
    }

    @Test
    fun `suggest keeps at most five tasks`() {
        val tasks = (1..10).map { index -> task(id = index.toLong(), title = "Задача $index") }

        val suggestions = SmartPlanner.suggest(tasks, now = now)

        assertEquals(5, suggestions.size)
        assertTrue(suggestions.all { it.start.isAfter(now) })
    }

    private fun task(
        id: Long,
        title: String,
        priority: Int = 1,
        createdAt: Long = 0,
        dueAt: Long? = null,
        isCompleted: Boolean = false,
    ) = TaskWithCategory(
        task = TaskEntity(
            id = id,
            title = title,
            priority = priority,
            createdAt = createdAt,
            dueAt = dueAt,
            isCompleted = isCompleted,
        ),
    )
}
