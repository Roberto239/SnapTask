package com.snaptask.app.study

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.ui.screens.taskeditor.TaskEditorUiState
import com.snaptask.app.ui.screens.taskeditor.asWrite
import com.snaptask.app.ui.screens.taskeditor.reviewItems
import com.snaptask.app.ui.screens.taskeditor.withEvent
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyScheduleTest {
    private val today = LocalDate.of(2026, 12, 23) // Wednesday

    @Test
    fun weekdayColumnsBecomeRecurringClassesWithRooms() {
        val text = """
            Расписание занятий
            Понедельник
            08:30–10:00 Математика ауд. 301 Иванов
            10:10-11:40 Физика, каб. 12
            Вторник | 12:00-13:30 | Программирование | ауд. 205
        """.trimIndent()
        val classes = StudySchedule.parse(text, today)
        assertEquals(3, classes.size)

        val math = classes[0]
        assertEquals("Математика", math.event.title)
        assertEquals("ауд. 301 Иванов", math.event.description)
        assertEquals(LocalDate.of(2026, 12, 28), math.event.date)
        assertEquals(LocalTime.of(8, 30), math.event.time)
        assertEquals(LocalTime.of(10, 0), math.event.endTime)
        assertEquals(RecurrenceUnit.WEEKLY, math.event.recurrence)
        assertEquals("Учёба", math.event.category)
        assertNull(math.until)

        val physics = classes[1]
        assertEquals("Физика", physics.event.title)
        assertEquals("каб. 12", physics.event.description)
        assertEquals(LocalDate.of(2026, 12, 28), physics.event.date)
        assertEquals(LocalTime.of(11, 40), physics.event.endTime)

        val programming = classes[2]
        assertEquals("Программирование", programming.event.title)
        assertEquals("ауд. 205", programming.event.description)
        assertEquals(LocalDate.of(2026, 12, 29), programming.event.date)
        assertEquals(LocalTime.of(12, 0), programming.event.time)
        assertEquals(LocalTime.of(13, 30), programming.event.endTime)
        assertNull(programming.until)
    }

    @Test
    fun explicitDateProducesOneOffEventAndKeepsTeacher() {
        val text = "25.12.2026 15:55-16:02 Защита лабораторной работы, ауд. 125, преподаватель Петров"
        val classes = StudySchedule.parse(text, today)
        assertEquals(1, classes.size)
        val item = classes.single()
        val event = item.event
        assertEquals("Защита лабораторной работы", event.title)
        assertEquals(LocalDate.of(2026, 12, 25), event.date)
        assertEquals(LocalTime.of(15, 55), event.time)
        assertEquals(LocalTime.of(16, 2), event.endTime)
        assertEquals(RecurrenceUnit.NONE, event.recurrence)
        assertTrue(event.description.contains("ауд. 125"))
        assertTrue(event.description.contains("преподаватель Петров"))
        assertNull(item.until)
    }

    @Test
    fun untilPhraseLimitsSeriesWithoutBecomingItsDate() {
        val item = StudySchedule.parse("Понедельник 09:00-10:30 История | до 25.05.2027", today).single()
        assertEquals("История", item.event.title)
        assertEquals(LocalDate.of(2026, 12, 28), item.event.date)
        assertEquals(LocalTime.of(9, 0), item.event.time)
        assertEquals(LocalTime.of(10, 30), item.event.endTime)
        assertEquals(RecurrenceUnit.WEEKLY, item.event.recurrence)
        assertEquals(LocalDate.of(2027, 5, 25), item.until)
    }

    @Test
    fun headerEndDateAppliesToFollowingWeeksOnly() {
        val text = """
            Расписание
            с 01.09.2026 до 30.12.2026
            Среда
            09:00-10:30 Химия ауд. 7
        """.trimIndent()
        val start = LocalDate.of(2026, 9, 1)
        val item = StudySchedule.parse(text, start).single()
        assertEquals("Химия", item.event.title)
        assertEquals("ауд. 7", item.event.description)
        assertEquals(LocalDate.of(2026, 9, 2), item.event.date)
        assertEquals(RecurrenceUnit.WEEKLY, item.event.recurrence)
        assertEquals(LocalDate.of(2026, 12, 30), item.until)

        // A per-line "до" must not leak into the next class and is not its date.
        val two = "Пн 09:00-10:30 История | до 25.12.2026\nВт 11:00-12:00 Право"
        val parsed = StudySchedule.parse(two, start)
        assertEquals(2, parsed.size)
        val history = parsed.single { it.event.title == "История" }
        assertEquals(LocalDate.of(2026, 12, 25), history.until)
        assertEquals(RecurrenceUnit.WEEKLY, history.event.recurrence)
        assertNull(parsed.single { it.event.title == "Право" }.until)
    }

    @Test
    fun invalidLinesAreSkippedAndDuplicatesCollapsed() {
        val text = """
            Пн 25:99-26:00 Ошибка
            Пн 10:00-10:00 Ноль
            Пн 10:00-11:00 Математика ауд. 1
            Пн 10:00-11:00 Математика ауд. 1
            Просто заметка без времени
            29.02.2027 10:00-11:00 Невозможно
        """.trimIndent()
        val classes = StudySchedule.parse(text, today)
        assertEquals(1, classes.size)
        assertEquals("Математика", classes.single().event.title)
    }

    @Test
    fun sixtyDistinctLessonsSurviveReviewAndBecomeSeparateWrites() {
        val text = (0 until 60).joinToString("\n") { i ->
            "Пн %02d:%02d Математика".format(8 + i / 6, i % 6 * 10)
        }
        val parsed = StudySchedule.fromText(text, today)
        val state = TaskEditorUiState(isLoading = false, review = parsed.reviewItems(emptyList()))
        assertEquals(60, state.selected.size)
        assertTrue(state.canSaveSelection)
        val tasks = state.selected.map { state.withEvent(it).asWrite(null).task }
        assertEquals(60, tasks.mapNotNull { it.dueAt }.distinct().size)
        assertTrue(tasks.all { it.recurrenceUnit == RecurrenceUnit.WEEKLY.value })
    }

    @Test
    fun capsAtSixtyEntriesSortedByDateAndTime() {
        val lines = (1..80).joinToString("\n") { i ->
            val day = ((i - 1) % 28) + 1
            val month = if (i <= 28) 1 else 2
            val hour = 8 + (i % 10)
            "%02d.%02d.2027 %02d:00-%02d:30 Занятие %d".format(day, month, hour, hour, i)
        }
        val classes = StudySchedule.parse(lines, today)
        assertEquals(60, classes.size)
        assertEquals(
            classes.sortedWith(compareBy({ it.event.date }, { it.event.time })),
            classes,
        )
        assertEquals(StudySchedule.fromText(lines, today), classes.map { it.event })
    }

    @Test
    fun spreadsheetRowsBecomeTimetableEntries() {
        val rows = listOf(
            listOf("День", "Время", "Предмет", "Аудитория", "Преподаватель"),
            listOf("Вторник", "10:00-11:30", "Программирование", "ауд. 205", "Сидоров"),
            listOf("", "", "", "", ""),
            listOf("Среда", "12:10-13:40", "Базы данных", "лаб. 3"),
        )
        val classes = StudySchedule.fromRows(rows, today)
        assertEquals(2, classes.size)

        // Sorted by date: Wednesday (today) comes before Tuesday of the next week.
        val databases = classes[0]
        assertEquals("Базы данных", databases.event.title)
        assertEquals(LocalDate.of(2026, 12, 23), databases.event.date)
        assertEquals("лаб. 3", databases.event.description)
        assertEquals(LocalTime.of(13, 40), databases.event.endTime)

        val programming = classes[1]
        assertEquals("Программирование", programming.event.title)
        assertEquals(LocalDate.of(2026, 12, 29), programming.event.date)
        assertEquals(LocalTime.of(10, 0), programming.event.time)
        assertEquals(LocalTime.of(11, 30), programming.event.endTime)
        assertTrue(programming.event.description.contains("ауд. 205"))
        assertTrue(programming.event.description.contains("Сидоров"))
    }

    @Test
    fun nextWeekdayIncludesToday() {
        assertEquals(today, StudySchedule.nextWeekday(today, DayOfWeek.WEDNESDAY))
        assertEquals(LocalDate.of(2026, 12, 28), StudySchedule.nextWeekday(today, DayOfWeek.MONDAY))
    }

    @Test
    fun oversizedTextIsIgnored() {
        assertTrue(StudySchedule.parse("Пн 10:00-11:00 Математика\n".repeat(10_000), today).isEmpty())
    }
}
