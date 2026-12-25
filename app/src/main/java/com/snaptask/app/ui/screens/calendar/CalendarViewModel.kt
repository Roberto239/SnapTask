package com.snaptask.app.ui.screens.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.CalendarMode
import com.snaptask.app.domain.DateUtils
import com.snaptask.app.domain.ScheduleAnalysis
import com.snaptask.app.domain.ScheduleAnalyzer
import com.snaptask.app.domain.TaskGrouping
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CalendarUiState(
    val mode: CalendarMode = CalendarMode.MONTH,
    val selectedDate: LocalDate = LocalDate.now(),
    val tasksByDate: Map<LocalDate, List<TaskWithCategory>> = emptyMap(),
    val analysis: ScheduleAnalysis = ScheduleAnalysis(),
    val isLoading: Boolean = true,
)

@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val tasksRepository: TasksRepository,
) : ViewModel() {

    private val selectedDate = MutableStateFlow(LocalDate.now())
    private val mode = MutableStateFlow(CalendarMode.MONTH)

    val uiState: StateFlow<CalendarUiState> = combine(
        tasksRepository.observeTasks(),
        selectedDate,
        mode,
    ) { tasks, date, currentMode ->
        val byDate = tasks
            .filter { it.task.dueAt != null }
            .groupBy { DateUtils.toLocalDate(it.task.dueAt!!) }
            .mapValues { (_, items) -> TaskGrouping.sort(items) }

        CalendarUiState(
            mode = currentMode,
            selectedDate = date,
            tasksByDate = byDate,
            analysis = ScheduleAnalyzer.analyze(tasks),
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CalendarUiState(),
    )

    fun selectDate(date: LocalDate) {
        selectedDate.value = date
    }

    fun setMode(newMode: CalendarMode) {
        mode.value = newMode
    }

    fun shiftPeriod(forward: Boolean) {
        val sign = if (forward) 1L else -1L
        selectedDate.update { date ->
            when (mode.value) {
                CalendarMode.DAY -> date.plusDays(sign)
                CalendarMode.WEEK -> date.plusWeeks(sign)
                CalendarMode.MONTH -> date.plusMonths(sign)
            }
        }
    }

    fun goToToday() {
        selectedDate.value = LocalDate.now()
    }

    fun setCompleted(item: TaskWithCategory, completed: Boolean) {
        viewModelScope.launch {
            tasksRepository.completeOccurrence(item.task, completed)
        }
    }
}
