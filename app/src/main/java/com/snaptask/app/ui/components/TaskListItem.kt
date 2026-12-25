package com.snaptask.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.DateUtils
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.domain.summary
import com.snaptask.app.ui.theme.color
import com.snaptask.app.ui.util.formatDateTime

@Composable
fun TaskListItem(
    item: TaskWithCategory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
) {
    val task = item.task
    val overdue = !task.isCompleted && task.dueAt?.let { it < System.currentTimeMillis() } == true

    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onCheckedChange != null) {
                Checkbox(
                    checked = task.isCompleted,
                    onCheckedChange = onCheckedChange,
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                        uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            } else {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .size(8.dp)
                        .background(
                            color = item.categoryColor?.let { Color(it) }
                                ?: MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        ),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                    color = if (task.isCompleted) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.categoryName != null || task.dueAt != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.categoryName != null) {
                            Text(
                                text = item.categoryName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (task.dueAt != null) {
                                Text(
                                    text = "  ·  ",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        task.dueAt?.let { dueAt ->
                            Text(
                                text = formatDateTime(dueAt),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (overdue) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                val dueDate = task.dueAt?.let { DateUtils.toLocalDate(it) }
                val recurrence = RecurrenceUnit.fromValue(task.recurrenceUnit)
                val offsets = ReminderOffsets.scheduled(ReminderOffsets.parse(task.reminderOffsets))
                val details = buildList {
                    if (item.checklistTotal > 0) add("Шаги: ${item.checklistDone}/${item.checklistTotal}")
                    if (task.durationMinutes != null) add("${task.durationMinutes} мин")
                    if (task.sharedAt != null) add("Отправлено")
                    recurrence.summary(dueDate)?.let(::add)
                    if (offsets.isNotEmpty()) {
                        add(
                            "Напоминания: " + offsets.joinToString(", ") { minutes ->
                                ReminderOffsets.labelLower(minutes)
                            },
                        )
                    }
                }
                if (details.isNotEmpty()) {
                    Text(
                        text = details.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        color = TaskPriority.fromValue(task.priority).color(),
                        shape = CircleShape,
                    ),
            )
            if (onRestore != null) {
                IconButton(
                    onClick = onRestore,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "Восстановить задачу",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
