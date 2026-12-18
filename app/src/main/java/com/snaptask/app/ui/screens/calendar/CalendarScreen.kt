package com.snaptask.app.ui.screens.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.CalendarMode
import com.snaptask.app.domain.CalendarUtils
import com.snaptask.app.domain.ScheduleAnalysis
import com.snaptask.app.ui.components.TaskListItem
import com.snaptask.app.ui.icons.AppIcons
import com.snaptask.app.ui.util.formatDayHeader
import com.snaptask.app.ui.util.formatMonth
import com.snaptask.app.ui.util.formatWeekRange
import com.snaptask.app.ui.util.formatWeekdayShort
import java.time.LocalDate
import java.time.YearMonth

private val WEEKDAY_LABELS = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

@Composable
fun CalendarScreen(
    onOpenTask: (Long) -> Unit,
    viewModel: CalendarViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val weekDays = remember(state.selectedDate) { CalendarUtils.weekDays(state.selectedDate) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Календарь",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = viewModel::goToToday) {
                Text("Сегодня")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CalendarMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.mode == mode,
                    onClick = { viewModel.setMode(mode) },
                    label = { Text(mode.label) },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { viewModel.shiftPeriod(forward = false) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Предыдущий период")
            }
            Text(
                text = calendarTitle(state),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { viewModel.shiftPeriod(forward = true) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Следующий период")
            }
        }

        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Загрузка…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "schedule-analysis") {
                ScheduleAnalysisCard(
                    analysis = state.analysis,
                    onOpenBusiestDay = {
                        state.analysis.busiestDate?.let(viewModel::selectDate)
                    },
                )
            }
            when (state.mode) {
                CalendarMode.MONTH -> {
                    item(key = "month-grid") {
                        MonthGrid(
                            month = YearMonth.from(state.selectedDate),
                            selectedDate = state.selectedDate,
                            tasksByDate = state.tasksByDate,
                            onSelect = viewModel::selectDate,
                        )
                    }
                    dayTasksSection(
                        date = state.selectedDate,
                        tasks = state.tasksByDate[state.selectedDate].orEmpty(),
                        onOpenTask = onOpenTask,
                        onCheckedChange = viewModel::setCompleted,
                    )
                }

                CalendarMode.WEEK -> {
                    item(key = "week-strip") {
                        WeekStrip(
                            days = weekDays,
                            selectedDate = state.selectedDate,
                            tasksByDate = state.tasksByDate,
                            onSelect = viewModel::selectDate,
                        )
                    }
                    weekDays.forEach { date ->
                        val tasks = state.tasksByDate[date].orEmpty()
                        item(key = "week-header-$date") {
                            Text(
                                text = formatDayHeader(date),
                                style = MaterialTheme.typography.titleSmall,
                                color = if (date == state.selectedDate) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        if (tasks.isEmpty()) {
                            item(key = "week-empty-$date") {
                                Text(
                                    text = "Нет задач",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                                )
                            }
                        } else {
                            items(tasks, key = { "week-task-$date-${it.task.id}" }) { item ->
                                TaskListItem(
                                    item = item,
                                    onClick = { onOpenTask(item.task.id) },
                                    onCheckedChange = { checked ->
                                        viewModel.setCompleted(item, checked)
                                    },
                                )
                            }
                        }
                    }
                }

                CalendarMode.DAY -> {
                    dayTasksSection(
                        date = state.selectedDate,
                        tasks = state.tasksByDate[state.selectedDate].orEmpty(),
                        onOpenTask = onOpenTask,
                        onCheckedChange = viewModel::setCompleted,
                    )
                }
            }
        }
    }
}

private fun calendarTitle(state: CalendarUiState): String = when (state.mode) {
    CalendarMode.DAY -> formatDayHeader(state.selectedDate)
    CalendarMode.WEEK -> formatWeekRange(state.selectedDate)
    CalendarMode.MONTH -> formatMonth(YearMonth.from(state.selectedDate))
}

@Composable
private fun ScheduleAnalysisCard(
    analysis: ScheduleAnalysis,
    onOpenBusiestDay: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.09f),
        ),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    AppIcons.AiSparkle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Анализ расписания",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            val busiest = analysis.busiestDate
            val text = when {
                analysis.hasOverdue -> {
                    "Просрочено: ${analysis.overdueCount} ${taskCountText(analysis.overdueCount)}. " +
                        "Перенесите задачи на свободный день."
                }
                busiest != null && analysis.busiestCount >= 4 -> {
                    "Самый плотный день — ${formatDayHeader(busiest)}: " +
                        "${analysis.busiestCount} ${taskCountText(analysis.busiestCount)}."
                }
                else -> {
                    "На ближайшую неделю ${analysis.nextWeekCount} " +
                        "${taskCountText(analysis.nextWeekCount)}. Расписание сбалансировано."
                }
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (busiest != null && analysis.busiestCount >= 4) {
                TextButton(
                    onClick = onOpenBusiestDay,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) {
                    Text("Открыть этот день")
                }
            }
        }
    }
}

private fun LazyListScope.dayTasksSection(
    date: LocalDate,
    tasks: List<TaskWithCategory>,
    onOpenTask: (Long) -> Unit,
    onCheckedChange: (TaskWithCategory, Boolean) -> Unit,
) {
    item(key = "day-header-$date") {
        Text(
            text = formatDayHeader(date),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
        )
    }
    if (tasks.isEmpty()) {
        item(key = "day-empty-$date") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "На этот день задач нет",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "Задачи без срока отображаются во вкладке «Задачи».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        items(tasks, key = { "day-task-$date-${it.task.id}" }) { item ->
            TaskListItem(
                item = item,
                onClick = { onOpenTask(item.task.id) },
                onCheckedChange = { checked -> onCheckedChange(item, checked) },
            )
        }
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    selectedDate: LocalDate,
    tasksByDate: Map<LocalDate, List<TaskWithCategory>>,
    onSelect: (LocalDate) -> Unit,
) {
    val days = remember(month) { CalendarUtils.monthGrid(month) }
    val today = LocalDate.now()

    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            WEEKDAY_LABELS.forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        days.chunked(7).forEach { week ->
            Row(modifier = Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    MonthDayCell(
                        date = date,
                        inMonth = YearMonth.from(date) == month,
                        selected = date == selectedDate,
                        today = date == today,
                        taskCount = tasksByDate[date].orEmpty().size,
                        onClick = { onSelect(date) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthDayCell(
    date: LocalDate,
    inMonth: Boolean,
    selected: Boolean,
    today: Boolean,
    taskCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = when {
        selected -> MaterialTheme.colorScheme.primary
        today -> MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        else -> androidx.compose.ui.graphics.Color.Transparent
    }
    val contentColor = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        inMonth -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }

    Surface(
        onClick = onClick,
        modifier = modifier
            .padding(2.dp)
            .aspectRatio(1f),
        shape = RoundedCornerShape(12.dp),
        color = background,
        border = if (today && !selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else {
            null
        },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize(),
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
            if (taskCount > 0) {
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(minOf(taskCount, 3)) {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .background(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    shape = CircleShape,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekStrip(
    days: List<LocalDate>,
    selectedDate: LocalDate,
    tasksByDate: Map<LocalDate, List<TaskWithCategory>>,
    onSelect: (LocalDate) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        days.forEach { date ->
            val selected = date == selectedDate
            Surface(
                onClick = { onSelect(date) },
                modifier = Modifier
                    .weight(1f)
                    .padding(2.dp),
                shape = RoundedCornerShape(16.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface
                },
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    Text(
                        text = formatWeekdayShort(date),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        text = date.dayOfMonth.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    val count = tasksByDate[date].orEmpty().size
                    if (count > 0) {
                        Text(
                            text = count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    } else {
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

private fun taskCountText(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    return when {
        mod100 in 11..14 -> "задач"
        mod10 == 1 -> "задача"
        mod10 in 2..4 -> "задачи"
        else -> "задач"
    }
}
