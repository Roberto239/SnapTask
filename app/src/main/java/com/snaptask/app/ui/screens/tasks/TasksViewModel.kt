package com.snaptask.app.ui.screens.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.TaskFilter
import com.snaptask.app.domain.TaskGroup
import com.snaptask.app.domain.TaskGrouping
import com.snaptask.app.domain.PlanSuggestion
import com.snaptask.app.domain.SmartPlanner
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TasksUiState(
    val filter: TaskFilter = TaskFilter.ALL,
    val query: String = "",
    val groups: List<TaskGroup> = emptyList(),
    val activeCount: Int = 0,
    val deletedCount: Int = 0,
    val unscheduledCount: Int = 0,
    val planSuggestions: List<PlanSuggestion> = emptyList(),
    val isLoading: Boolean = true,
)

@HiltViewModel
class TasksViewModel @Inject constructor(
    private val tasksRepository: TasksRepository,
) : ViewModel() {

    private val filter = MutableStateFlow(TaskFilter.ALL)
    private val query = MutableStateFlow("")
    private val planSuggestions = MutableStateFlow<List<PlanSuggestion>>(emptyList())

    val uiState: StateFlow<TasksUiState> = combine(
        tasksRepository.observeTasks(),
        tasksRepository.observeDeletedTasks(),
        filter,
        query,
        planSuggestions,
    ) { tasks, deletedTasks, currentFilter, currentQuery, suggestions ->
        val groups = if (currentFilter == TaskFilter.DELETED) {
            TaskGrouping.deletedGroups(deletedTasks, currentQuery)
        } else {
            TaskGrouping.filterAndGroup(tasks, currentFilter, currentQuery)
        }

        TasksUiState(
            filter = currentFilter,
            query = currentQuery,
            groups = groups,
            activeCount = tasks.count { !it.task.isCompleted },
            deletedCount = deletedTasks.size,
            unscheduledCount = tasks.count { !it.task.isCompleted && it.task.dueAt == null },
            planSuggestions = suggestions,
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TasksUiState(),
    )

    fun setFilter(newFilter: TaskFilter) {
        filter.value = newFilter
    }

    fun setQuery(newQuery: String) {
        query.value = newQuery
    }

    fun setCompleted(item: TaskWithCategory, completed: Boolean) {
        viewModelScope.launch {
            tasksRepository.completeOccurrence(item.task, completed)
        }
    }

    fun restoreTask(item: TaskWithCategory) {
        viewModelScope.launch {
            tasksRepository.restoreTask(item.task.id)
        }
    }

    fun clearTrash() {
        viewModelScope.launch {
            tasksRepository.clearTrash()
        }
    }

    fun planUnscheduled() {
        viewModelScope.launch {
            val tasks = tasksRepository.observeTasks().first()
            planSuggestions.value = SmartPlanner.suggest(tasks)
        }
    }

    fun applyPlan() {
        val suggestions = planSuggestions.value
        if (suggestions.isEmpty()) return
        viewModelScope.launch {
            suggestions.forEach { suggestion ->
                tasksRepository.updateDueAt(suggestion.taskId, suggestion.dueAtMillis)
            }
            planSuggestions.value = emptyList()
        }
    }

    fun dismissPlan() {
        planSuggestions.value = emptyList()
    }
}
