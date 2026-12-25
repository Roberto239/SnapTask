package com.snaptask.app.ui.screens.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.domain.TaskFilter
import com.snaptask.app.domain.TaskGroup
import com.snaptask.app.ui.components.SnapChoiceChip
import com.snaptask.app.ui.components.SnapOutlinedButton
import com.snaptask.app.ui.components.TaskListItem
import com.snaptask.app.ui.components.snapFieldColors
import com.snaptask.app.ui.components.snapHeaderSurface
import com.snaptask.app.ui.icons.AppIcons
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PLAN_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale("ru"))

@Composable
fun TasksScreen(
    onAddTask: () -> Unit,
    onOpenTask: (Long) -> Unit,
    viewModel: TasksViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showClearTrashDialog by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapHeaderSurface(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SnapTask",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "Фотография → напоминание",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                ) {
                    Text(
                        text = if (state.filter == TaskFilter.DELETED) {
                            "${state.deletedCount} в корзине"
                        } else {
                            "${state.activeCount} активных"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                if (state.filter == TaskFilter.DELETED && state.deletedCount > 0) {
                    SnapOutlinedButton(
                        onClick = { showClearTrashDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.padding(start = 6.dp),
                    ) {
                        Text("Очистить")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                placeholder = { Text("Поиск по задачам") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = if (state.query.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Очистить поиск")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = snapFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TaskFilter.entries.forEach { filter ->
                    SnapChoiceChip(
                        selected = state.filter == filter,
                        onClick = { viewModel.setFilter(filter) },
                        label = filter.label,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            if (state.filter != TaskFilter.DELETED && state.unscheduledCount > 0) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            AppIcons.AiSparkle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Без срока: ${state.unscheduledCount}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Разложу задачи по свободным слотам",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        SnapOutlinedButton(
                            onClick = viewModel::planUnscheduled,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("Спланировать")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (!state.isLoading) {
                if (state.groups.isEmpty()) {
                    EmptyState(filter = state.filter, hasQuery = state.query.isNotBlank())
                } else {
                    TaskGroups(
                        groups = state.groups,
                        isTrash = state.filter == TaskFilter.DELETED,
                        onOpenTask = onOpenTask,
                        onCheckedChange = viewModel::setCompleted,
                        onRestore = viewModel::restoreTask,
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = onAddTask,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Добавить задачу")
        }

        if (showClearTrashDialog) {
            AlertDialog(
                onDismissRequest = { showClearTrashDialog = false },
                title = { Text("Очистить корзину?") },
                text = { Text("Удалённые задачи будут удалены навсегда.") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.clearTrash()
                            showClearTrashDialog = false
                        },
                    ) {
                        Text("Очистить")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClearTrashDialog = false }) {
                        Text("Отмена")
                    }
                },
            )
        }
        if (state.planSuggestions.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = viewModel::dismissPlan,
                title = { Text("План на день") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.planSuggestions.forEach { suggestion ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = suggestion.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = suggestion.start.format(PLAN_TIME_FORMAT),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::applyPlan) {
                        Text("Применить")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPlan) {
                        Text("Отмена")
                    }
                },
            )
        }
    }
}

@Composable
private fun TaskGroups(
    groups: List<TaskGroup>,
    isTrash: Boolean,
    onOpenTask: (Long) -> Unit,
    onCheckedChange: (com.snaptask.app.data.local.TaskWithCategory, Boolean) -> Unit,
    onRestore: (com.snaptask.app.data.local.TaskWithCategory) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        groups.forEach { group ->
            item(key = "header-${group.title}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp)
                        .snapHeaderSurface(shape = RoundedCornerShape(10.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = group.tasks.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(group.tasks, key = { "task-${it.task.id}" }) { item ->
                TaskListItem(
                    item = item,
                    onClick = if (isTrash) {
                        { onRestore(item) }
                    } else {
                        { onOpenTask(item.task.id) }
                    },
                    onCheckedChange = if (isTrash) {
                        null
                    } else {
                        { checked -> onCheckedChange(item, checked) }
                    },
                    onRestore = if (isTrash) {
                        { onRestore(item) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun EmptyState(filter: TaskFilter, hasQuery: Boolean) {
    val title: String
    val message: String
    when {
        hasQuery -> {
            title = "Ничего не найдено"
            message = "Попробуйте изменить запрос или выбрать другой фильтр."
        }

        filter == TaskFilter.COMPLETED -> {
            title = "Нет выполненных задач"
            message = "Выполненные задачи будут собираться здесь."
        }

        filter == TaskFilter.DELETED -> {
            title = "Корзина пуста"
            message = "Нажмите на задачу в корзине, чтобы восстановить её."
        }

        filter == TaskFilter.TODAY -> {
            title = "На сегодня задач нет"
            message = "Добавьте задачу со сроком на сегодня."
        }

        filter == TaskFilter.OVERDUE -> {
            title = "Просроченных задач нет"
            message = "Так держать."
        }

        else -> {
            title = "Пока нет задач"
            message = "Добавьте задачу вручную или сделайте фото — текст распознается автоматически."
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
