package com.snaptask.app.ui.screens.taskeditor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.ui.components.SnapChoiceChip
import com.snaptask.app.ui.components.SnapOutlinedButton
import com.snaptask.app.ui.components.snapFieldColors
import com.snaptask.app.ui.util.formatDateWithYear
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewSheet(state: TaskEditorUiState, vm: TaskEditorViewModel) {
    val count = state.review.size
    val selected = state.selected.size
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !state.isSaving })
    ModalBottomSheet(onDismissRequest = vm::dismissReview, sheetState = sheet, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (count > 1) "Найдено $count ${reminderNoun(count)}" else "Проверьте напоминание",
                style = MaterialTheme.typography.titleLarge,
            )
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.analysisStatus?.let { status ->
                    item { Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                }
                if (state.hasContent) {
                    item {
                        Text(
                            if (count > 1) "Выбранные задачи сохранятся отдельно. Текущая форма останется открытой."
                            else "Проверьте изменения перед заполнением текущей формы.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (count > 1) {
                    item {
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(onClick = { vm.selectNewReminders(true) }, modifier = Modifier.weight(1f),
                                enabled = !state.busy && state.review.any { it.duplicate == null }) {
                                Text("Выбрать новые")
                            }
                            TextButton(onClick = { vm.selectNewReminders(false) }, modifier = Modifier.weight(1f),
                                enabled = !state.busy && selected > 0) { Text("Снять выбор") }
                        }
                    }
                }
                itemsIndexed(state.review) { i, item ->
                    ReviewCard(item, state, showCheck = count > 1 || item.duplicate != null) {
                        vm.changeReview(i, it)
                    }
                }
            }
            if (selected > 0 && !state.canSaveSelection) {
                Text("Проверьте названия, даты и интервалы. Время начала у задач на одну дату должно различаться.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (count > 1 || state.review.first().duplicate != null) {
                val focus = LocalFocusManager.current
                Button(onClick = {
                    focus.clearFocus()
                    vm.saveSelected()
                }, enabled = !state.busy && state.canSaveSelection,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(when {
                        state.isSaving -> "Сохраняю…"
                        state.selected.any { it.merge } -> "Сохранить выбранные ($selected)"
                        else -> "Создать $selected ${reminderNoun(selected)}"
                    })
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = vm::dismissReview, enabled = !state.isSaving) { Text("Отмена") }
                Spacer(Modifier.weight(1f))
                if (count > 1 || state.review.first().duplicate != null) {
                    TextButton(onClick = vm::useFirst, enabled = !state.isSaving) {
                        Text(if (count > 1) "Только первое" else "В редактор")
                    }
                } else {
                    Button(onClick = vm::useFirst, enabled = !state.isSaving) { Text("Заполнить форму") }
                }
            }
        }
    }
}

private fun reminderNoun(count: Int) = when {
    count % 100 in 11..14 -> "напоминаний"
    count % 10 == 1 -> "напоминание"
    count % 10 in 2..4 -> "напоминания"
    else -> "напоминаний"
}

@Composable
private fun ReviewCard(item: ReviewItem, state: TaskEditorUiState, showCheck: Boolean, change: (ReviewItem) -> Unit) {
    val e = item.event
    var picker by remember { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (item.selected) colors.surfaceContainerHigh else colors.surfaceContainerLow,
        ),
        border = BorderStroke(
            1.dp,
            if (item.selected) colors.primary else colors.outlineVariant,
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showCheck) Checkbox(checked = item.selected, enabled = !state.isSaving,
                    modifier = Modifier.semantics { contentDescription = "Выбрать напоминание ${e.title}" },
                    onCheckedChange = { change(item.copy(selected = it)) })
                OutlinedTextField(
                    value = e.title, onValueChange = { change(item.copy(event = e.copy(title = it))) },
                    label = { Text("Название") }, minLines = 1, maxLines = 3, modifier = Modifier.weight(1f),
                    colors = snapFieldColors(),
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SnapOutlinedButton(
                    onClick = { picker = "date" },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) { Text(e.date?.let(::formatDateWithYear) ?: "Указать дату") }
                SnapOutlinedButton(
                    onClick = { picker = "start" },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) { Text(e.time?.format(CLOCK) ?: "Начало") }
                Text("–")
                SnapOutlinedButton(
                    onClick = { picker = "end" },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) { Text(e.endTime?.format(CLOCK) ?: "Конец") }
            }
            if (e.date?.isBefore(LocalDate.now()) == true) {
                Text("Дата уже прошла", style = MaterialTheme.typography.labelMedium, color = colors.error)
            }
            if (e.date != null && e.time == null) {
                Text("Время не указано. Для создания: ${state.dueTime.format(CLOCK)}",
                    style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(
                value = e.description, onValueChange = { change(item.copy(event = e.copy(description = it))) },
                label = { Text("Описание") }, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                colors = snapFieldColors(),
            )
            item.duplicate?.let { existing ->
                Text("Уже есть: ${existing.title}", style = MaterialTheme.typography.labelLarge)
                SnapChoiceChip(selected = item.merge, onClick = {
                    change(item.copy(merge = !item.merge, selected = true))
                }, label = "Объединить с существующей")
                if (item.selected && !item.merge) {
                    Text("Будет создана ещё одна задача", style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { details = !details }) {
                Text(if (details) "Свернуть" else listOfNotNull(e.category, e.priority?.label,
                    e.recurrence.takeUnless { it == RecurrenceUnit.NONE }?.label,
                    e.checklist.takeIf { it.isNotEmpty() }?.let { "Шаги: ${it.size}" }).joinToString(" · ").ifBlank { "Ещё поля" })
            }
            if (details) {
                ChoiceRow(RecurrenceUnit.entries, e.recurrence, { it.label }) {
                    change(item.copy(event = e.copy(recurrence = it), until = item.until.takeUnless { _ -> it == RecurrenceUnit.NONE }))
                }
                if (e.recurrence != RecurrenceUnit.NONE) {
                    SnapOutlinedButton(
                        onClick = { picker = "until" },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) { Text("До: ${item.until?.let(::formatDateWithYear) ?: "без ограничения"}") }
                }
                ChoiceRow(TaskPriority.entries, e.priority ?: TaskPriority.NORMAL, { it.label }) {
                    change(item.copy(event = e.copy(priority = it)))
                }
                ChoiceRow(listOf(null) + state.categories.map { it.name }, e.category, { it ?: "Без категории" }) {
                    change(item.copy(event = e.copy(category = it)))
                }
                OutlinedTextField(value = e.checklist.joinToString("\n"), onValueChange = {
                    change(item.copy(event = e.copy(checklist = it.lines())))
                }, label = { Text("Шаги · по одному в строке") }, modifier = Modifier.fillMaxWidth(),
                    colors = snapFieldColors())
            }
        }
    }
    when (picker) {
        "date", "until" -> EditorDateDialog(
            if (picker == "date") e.date else item.until ?: e.date, { picker = "" },
            allowClear = picker == "until" || e.time == null,
        ) { date ->
            change(if (picker == "date") item.copy(event = e.copy(date = date)) else item.copy(until = date))
        }
        "start", "end" -> EditorTimeDialog(if (picker == "start") e.time else e.endTime ?: e.time, { picker = "" },
            allowClear = picker == "end") { time ->
            change(item.copy(event = if (picker == "start") e.copy(time = time) else e.copy(endTime = time)))
        }
    }
}

@Composable
internal fun <T> ChoiceRow(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { value ->
            SnapChoiceChip(selected = value == selected, onClick = { onSelect(value) }, label = label(value))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorDateDialog(initial: LocalDate?, close: () -> Unit, allowClear: Boolean = true, accept: (LocalDate?) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis =
        (initial ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(onDismissRequest = close, confirmButton = {
        TextButton(onClick = {
            state.selectedDateMillis?.let { accept(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
            close()
        }, enabled = state.selectedDateMillis != null) { Text("ОК") }
    }, dismissButton = {
        Row {
            if (allowClear && initial != null) TextButton(onClick = { accept(null); close() }) { Text("Убрать") }
            TextButton(onClick = close) { Text("Отмена") }
        }
    }) { DatePicker(state = state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTimeDialog(initial: LocalTime?, close: () -> Unit, allowClear: Boolean = false, accept: (LocalTime?) -> Unit) {
    val state = rememberTimePickerState(initialHour = initial?.hour ?: 9, initialMinute = initial?.minute ?: 0, is24Hour = true)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (allowClear) "Конец события" else "Время напоминания") },
        text = { TimePicker(state = state, modifier = Modifier.heightIn(max = 430.dp)) },
        confirmButton = { TextButton(onClick = { accept(LocalTime.of(state.hour, state.minute)); close() }) { Text("ОК") } },
        dismissButton = {
            Row {
                if (allowClear) TextButton(onClick = { accept(null); close() }) { Text("Убрать") }
                TextButton(onClick = close) { Text("Отмена") }
            }
        },
    )
}
