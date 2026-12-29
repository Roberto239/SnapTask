package com.snaptask.app.ui.screens.taskeditor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.audio.VoiceNoteCard
import com.snaptask.app.audio.rememberVoiceSession
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.domain.TextSchedule
import com.snaptask.app.domain.summary
import com.snaptask.app.ui.components.PhotoImage
import com.snaptask.app.ui.components.PhotoViewerDialog
import com.snaptask.app.ui.components.SnapChoiceChip
import com.snaptask.app.ui.components.SnapOutlinedButton
import com.snaptask.app.ui.components.snapFieldColors
import com.snaptask.app.ui.components.snapScreenBackground
import com.snaptask.app.ui.icons.AppIcons
import com.snaptask.app.ui.screens.camera.CameraCaptureScreen
import com.snaptask.app.ui.util.formatDateTime
import com.snaptask.app.ui.util.formatDateWithYear
import java.time.LocalDate

private enum class Popup { PHOTO, VIEW, CODE, SHARE, SENT, MANUAL, PASTE, DELETE, TIMETABLE, DATE, START, END, UNTIL, LEAD }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditorScreen(onClose: () -> Unit, viewModel: TaskEditorViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val voiceNote = rememberVoiceSession(viewModel::setVoicePath)
    val recording = voiceNote.started != null
    val back: () -> Unit = { if (recording) voiceNote.finish() else onClose() }
    val focus = LocalFocusManager.current
    LaunchedEffect(state.notice) {
        if (state.notice != null) focus.clearFocus()
    }
    var popup by rememberSaveable { mutableStateOf<Popup?>(null) }
    var camera by rememberSaveable { mutableStateOf(false) }
    var scan by rememberSaveable { mutableStateOf(false) }
    var askSent by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val close = { popup = null }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startVoiceInput() else viewModel.onVoicePermissionDenied()
    }
    val startVoice = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            viewModel.startVoiceInput() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(viewModel::importPhoto) }
    val schedule = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(viewModel::importSchedule) }
    val share = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (askSent) popup = Popup.SENT
        askSent = false
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                TaskEditorEvent.Close -> onClose()
                is TaskEditorEvent.Share -> {
                    askSent = event.askSent
                    runCatching { share.launch(event.intent) }.onFailure {
                        askSent = false
                        viewModel.reportError("Не удалось открыть приложение для отправки")
                    }
                }
            }
        }
    }
    LaunchedEffect(state.autoStartAction) {
        when (state.autoStartAction) {
            EDITOR_ACTION_VOICE -> startVoice()
            EDITOR_ACTION_PHOTO -> camera = true
        }
        viewModel.consumeAutoStartAction()
    }
    BackHandler(enabled = state.isSaving || recording) { if (!state.isSaving) back() }
    if (camera) {
        BackHandler { camera = false }
        CameraCaptureScreen(
            onCaptured = { file ->
                camera = false
                if (scan) viewModel.scanCode(file) else viewModel.onPhotoCaptured(file)
            },
            onClose = { camera = false }, createPhotoFile = viewModel::newPhotoFile,
        )
        return
    }
    Column(Modifier.fillMaxSize().snapScreenBackground()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = back, enabled = !state.isSaving) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text(if (state.isNew) "Новая задача" else "Задача", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleLarge)
            Box {
                FilledTonalIconButton(onClick = { menu = true }, enabled = !state.busy && !recording) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Действия")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    fun open(value: Popup) { menu = false; popup = value }
                    DropdownMenuItem(text = { Text("Сканировать код") }, onClick = { open(Popup.CODE) })
                    DropdownMenuItem(text = { Text("Импорт расписания") }, onClick = { open(Popup.TIMETABLE) })
                    DropdownMenuItem(text = { Text("Напомнить другому") }, onClick = { open(Popup.SHARE) },
                        enabled = state.title.isNotBlank())
                    if (state.photoPath != null) {
                        DropdownMenuItem(text = { Text("Исправить текст с фото") }, onClick = {
                            menu = false
                            viewModel.editPhotoText()
                        })
                        DropdownMenuItem(text = { Text("Отправить в ChatGPT") }, onClick = { open(Popup.MANUAL) })
                        DropdownMenuItem(text = { Text("Вставить ответ") }, onClick = { open(Popup.PASTE) })
                    }
                    if (!state.isNew) {
                        DropdownMenuItem(text = { Text("Удалить", color = MaterialTheme.colorScheme.error) }, onClick = { open(Popup.DELETE) })
                    }
                }
            }
            Button(
                onClick = { if (voiceNote.finish()) viewModel.save() },
                enabled = !state.busy,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.padding(start = 6.dp),
            ) {
                Text(if (state.isSaving) "Сохраняю…" else "Сохранить")
            }
        }
        if (state.isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        if (state.review.isEmpty()) state.errorMessage?.let { message ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f).padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = viewModel::clearMessage) { Icon(Icons.Filled.Close, "Скрыть ошибку") }
                }
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 18.dp)
                .padding(top = 6.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CapturePanel(state, viewModel, startVoice, { popup = Popup.PHOTO }, { popup = Popup.VIEW }, recording)
            state.notice?.let { notice ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                    if (state.canUndo) SnapOutlinedButton(
                        onClick = viewModel::undoFill,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Отменить") }
                }
            }
            OutlinedTextField(
                value = state.title, onValueChange = viewModel::setTitle, label = { Text("Название") },
                placeholder = { Text("Что нужно сделать?") }, isError = state.titleError != null,
                supportingText = state.titleError?.let { error -> { Text(error) } },
                maxLines = 3, shape = RoundedCornerShape(16.dp),
                colors = snapFieldColors(), modifier = Modifier.fillMaxWidth(),
            )
            val hint = remember(state.title) { TextSchedule.suggest(state.title) }
            if (hint != null) {
                val preview = listOfNotNull(
                    hint.date?.let(::formatDateWithYear), hint.time?.format(CLOCK),
                    hint.offsetMinutes?.let(ReminderOffsets::label),
                ).joinToString(" · ")
                FilledTonalButton(onClick = { viewModel.applyHint(hint) },
                    enabled = hint.date != null || state.dueDate != null) { Text("Применить: $preview") }
            }
            OutlinedTextField(
                value = state.notes, onValueChange = viewModel::setNotes, label = { Text("Описание") },
                placeholder = { Text("Детали, адрес, сумма…") }, minLines = 2,
                shape = RoundedCornerShape(16.dp), colors = snapFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            state.sharedAt?.let { Text("Отправлено · ${formatDateTime(it)}", style = MaterialTheme.typography.labelMedium) }
            Section("Шаблоны")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Пара", "Дедлайн", "День рождения", "Годовщина").forEach { label ->
                    SnapOutlinedButton(
                        onClick = { viewModel.setTemplate(label) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) { Text(label) }
                }
            }
            SchedulePanel(state, viewModel) { popup = it }
            Section("Приоритет")
            ChoiceRow(TaskPriority.entries, state.priority, { it.label }, viewModel::setPriority)
            Section("Категория")
            ChoiceRow(listOf(null) + state.categories.map { it.id }, state.categoryId, { id ->
                state.categories.find { it.id == id }?.name ?: "Без категории"
            }, viewModel::setCategory)
            val study = state.categories.any { it.id == state.categoryId && it.name.equals("Учёба", true) }
            Section(if (study) "Чек-лист · что взять" else "Чек-лист")
            state.checklist.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item.isDone, onCheckedChange = { viewModel.changeItem(index, item.copy(isDone = it)) })
                    OutlinedTextField(
                        value = item.text, onValueChange = { viewModel.changeItem(index, item.copy(text = it)) },
                        label = { Text("Шаг ${index + 1}") }, shape = RoundedCornerShape(14.dp),
                        colors = snapFieldColors(), modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { viewModel.changeItem(index, null) }) { Icon(Icons.Filled.Close, "Удалить пункт") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SnapOutlinedButton(
                    onClick = viewModel::addChecklistItem,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Добавить пункт")
                }
                if (state.photoPath != null) {
                    SnapOutlinedButton(
                        onClick = viewModel::checklistFromPhoto,
                        enabled = !state.busy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("Список с фото")
                    }
                }
            }
            VoiceNoteCard(text = listOf(state.title, state.notes).filter { it.isNotBlank() }.joinToString(". "),
                voicePath = state.voicePath, session = voiceNote, enabled = !state.busy)
        }
    }
    if (state.review.isNotEmpty()) ReviewSheet(state, viewModel)
    state.photoTextDraft?.let { text ->
        PhotoTextDialog(text, state.photoReading, viewModel::changePhotoText, viewModel::applyPhotoText)
    }
    if (state.showVoiceSheet) VoiceInputSheet(
        phase = state.voicePhase, text = state.voiceText, error = state.voiceError,
        onStop = viewModel::stopVoiceInput, onRetry = viewModel::startVoiceInput, onCancel = viewModel::cancelVoiceInput,
    )
    when (popup) {
        Popup.PHOTO, Popup.CODE -> {
            val isCode = popup == Popup.CODE
            ModalBottomSheet(onDismissRequest = close) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isCode) "Сканировать код" else "Источник фото", style = MaterialTheme.typography.titleLarge)
                    Button(onClick = { scan = isCode; camera = true; close() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(AppIcons.PhotoCamera, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Камера")
                    }
                    if (isCode) {
                        if (state.photoPath != null) SnapOutlinedButton(
                            onClick = { close(); viewModel.scanCode() }, modifier = Modifier.fillMaxWidth(),
                        ) { Text("На прикреплённом фото") }
                        Text("QR, EAN, Code 128 · результат попадёт в описание.", style = MaterialTheme.typography.bodySmall)
                    } else SnapOutlinedButton(onClick = {
                        close()
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(AppIcons.PhotoLibrary, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Галерея")
                    }
                }
            }
        }
        Popup.DATE -> EditorDateDialog(state.dueDate, close, accept = viewModel::setDueDate)
        Popup.UNTIL -> EditorDateDialog(state.until ?: state.dueDate, close, accept = viewModel::setUntil)
        Popup.START -> EditorTimeDialog(state.dueTime, close) { it?.let(viewModel::setDueTime) }
        Popup.END -> EditorTimeDialog(state.endTime ?: state.dueTime.plusHours(1), close, true, viewModel::setEndTime)
        Popup.VIEW -> state.photoPath?.let { PhotoViewerDialog(path = it, onDismiss = close) }
        Popup.SHARE, Popup.MANUAL -> {
            val manual = popup == Popup.MANUAL
            var includePhoto by remember { mutableStateOf(false) }
            AlertDialog(onDismissRequest = close,
                title = { Text(if (manual) "Отправить в ChatGPT" else "Напомнить другому") },
                text = {
                    Column {
                        Text(if (manual) "Во внешнее приложение уйдут запрос и текст с фото. Затем выберите «Вставить ответ» в меню задачи."
                        else "Проверьте название, срок, описание и чек-лист. Выберите получателя в следующем окне.")
                        if (state.photoPath != null) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = includePhoto, onCheckedChange = { includePhoto = it })
                            Text("Приложить фото без метаданных")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = {
                    close()
                    if (manual) viewModel.sendToChatGpt(includePhoto) else viewModel.share(includePhoto)
                }) { Text("Продолжить") } },
                dismissButton = { TextButton(onClick = close) { Text("Отмена") } },
            )
        }
        Popup.PASTE, Popup.LEAD -> {
            val lead = popup == Popup.LEAD
            var value by remember { mutableStateOf(if (lead) "7" else "") }
            AlertDialog(onDismissRequest = close,
                title = { Text(if (lead) "Напомнить заранее" else "Вставить ответ") },
                text = { OutlinedTextField(value, onValueChange = { value = it.take(if (lead) 2 else 64_000) },
                    label = { Text(if (lead) "За сколько дней (1–30)" else "JSON из ChatGPT") }, maxLines = 8,
                    colors = snapFieldColors()) },
                confirmButton = { TextButton(
                    enabled = if (lead) (value.toIntOrNull() ?: 0) in 1..30 else value.isNotBlank(),
                    onClick = { close(); if (lead) viewModel.setEarlyDays(value.toInt()) else viewModel.pasteManual(value) },
                ) { Text(if (lead) "Добавить" else "Проверить") } },
                dismissButton = { TextButton(onClick = close) { Text("Отмена") } },
            )
        }
        Popup.TIMETABLE -> AlertDialog(onDismissRequest = close,
            title = { Text("Импорт расписания") },
            text = { Text("Выберите ICS, XLSX, CSV или PDF. Расписание с сайта можно выделить и отправить в SnapTask через «Поделиться». Проверьте даты и повторы перед созданием.") },
            confirmButton = { TextButton(onClick = {
                close()
                schedule.launch(arrayOf("text/calendar", "text/csv", "text/plain", "application/pdf",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream"))
            }) { Text("Выбрать файл") } },
            dismissButton = { TextButton(onClick = close) { Text("Отмена") } },
        )
        Popup.DELETE, Popup.SENT -> {
            val deleting = popup == Popup.DELETE
            AlertDialog(onDismissRequest = close,
                title = { Text(if (deleting) "Переместить задачу в корзину?" else "Удалось отправить?") },
                text = { Text(if (deleting) "Задачу можно восстановить из корзины." else "Метка останется в задаче после сохранения.") },
                confirmButton = { TextButton(onClick = {
                    close()
                    if (deleting) viewModel.delete() else viewModel.markShared()
                }) { Text(if (deleting) "В корзину" else "Отправлено") } },
                dismissButton = { TextButton(onClick = close) { Text("Отмена") } },
            )
        }
        null -> Unit
    }
}

@Composable
internal fun PhotoTextDialog(
    text: String,
    reading: PhotoReading?,
    change: (String?) -> Unit,
    analyze: () -> Unit,
) {
    val dismiss = { change(null) }
    val overLimit = text.length > PHOTO_TEXT_LIMIT
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Текст с фото") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                reading?.let { Text(it.status, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = text, onValueChange = { change(it) },
                    label = { Text("Исправьте ошибки распознавания") },
                    minLines = 3, maxLines = 9, modifier = Modifier.fillMaxWidth(),
                    colors = snapFieldColors(), isError = overLimit,
                )
                if (overLimit) Text("Сократите текст до $PHOTO_TEXT_LIMIT символов.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = analyze, enabled = text.isNotBlank() && !overLimit) { Text("Разобрать текст") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
    )
}

@Composable
private fun CapturePanel(
    state: TaskEditorUiState, vm: TaskEditorViewModel, voice: () -> Unit,
    select: () -> Unit, preview: () -> Unit, recording: Boolean,
) {
    val photo = state.photoPath
    val enabled = !state.busy && !recording
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (photo != null) {
                Box {
                    PhotoImage(path = photo, contentScale = ContentScale.Fit, maxDimension = 1100,
                        modifier = Modifier.fillMaxWidth().height(166.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = preview))
                    Surface(shape = RoundedCornerShape(12.dp), modifier = Modifier.align(Alignment.TopEnd)) {
                        IconButton(onClick = vm::removePhoto, enabled = enabled) { Icon(Icons.Filled.Delete, "Удалить фотографию") }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = select, enabled = enabled, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)) {
                    Icon(AppIcons.PhotoCamera, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (photo == null) "Добавить фото" else "Заменить фото")
                }
                SnapOutlinedButton(onClick = voice, enabled = enabled, modifier = Modifier.weight(1.13f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 12.dp)) {
                    Icon(AppIcons.Microphone, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Заполнить голосом")
                }
            }
            if (photo != null || state.progress != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = vm::analyzePhoto, enabled = enabled && photo != null, modifier = Modifier.weight(1f)) {
                        if (state.progress != null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(AppIcons.AiSparkle, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(state.progress ?: "Заполнить по фото")
                    }
                    if (state.progress != null) IconButton(onClick = vm::cancelAction) { Icon(Icons.Filled.Close, "Отмена анализа") }
                }
            }
            state.analysisStatus?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

@Composable
private fun SchedulePanel(state: TaskEditorUiState, vm: TaskEditorViewModel, open: (Popup) -> Unit) {
    Section("Срок")
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            ) {
                SnapOutlinedButton(
                    onClick = { open(Popup.DATE) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(state.dueDate?.let(::formatDateWithYear) ?: "Выбрать дату")
                }
                if (state.dueDate != null) {
                    SnapOutlinedButton(
                        onClick = { open(Popup.START) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) { Text(state.dueTime.format(CLOCK)) }
                    Text("–")
                    SnapOutlinedButton(
                        onClick = { open(Popup.END) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) { Text(state.endTime?.format(CLOCK) ?: "Конец") }
                    IconButton(onClick = { vm.setDueDate(null) }) { Icon(Icons.Filled.Close, "Убрать срок") }
                }
            }
            if (state.dueDate?.isBefore(LocalDate.now()) == true) {
                Text("Дата уже прошла", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
    Section("Повторение")
    ChoiceRow(RecurrenceUnit.entries, state.recurrence, { it.label }, vm::setRecurrence)
    state.recurrence.summary(state.dueDate)?.let {
        Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        SnapOutlinedButton(
            onClick = { open(Popup.UNTIL) },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) { Text("До: ${state.until?.let(::formatDateWithYear) ?: "без ограничения"}") }
    }
    if (state.dueDate == null) return
    Section("Напоминания")
    Text("В срок и до трёх раз заранее", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val hint = TextSchedule.recommendedOffset(state.title, state.priority)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val options = (listOfNotNull(hint) + ReminderOffsets.PRESETS.map { it.minutes } + state.reminderOffsets).distinct()
        options.forEach { minutes ->
            SnapChoiceChip(selected = minutes in state.reminderOffsets, onClick = { vm.toggleReminderOffset(minutes) },
                leadingIcon = if (minutes == hint) { { Icon(AppIcons.AiSparkle, "Подсказка", Modifier.size(16.dp)) } } else null,
                label = ReminderOffsets.label(minutes))
        }
        SnapOutlinedButton(
            onClick = { open(Popup.LEAD) },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) { Text("За N дней") }
    }
    Section("Настойчивое напоминание")
    ChoiceRow(listOf(0, 5, 10, 15), state.escalationMinutes,
        { if (it == 0) "Выкл." else "$it мин" }, vm::setEscalation)
}

@Composable
private fun Section(label: String) {
    Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
}
