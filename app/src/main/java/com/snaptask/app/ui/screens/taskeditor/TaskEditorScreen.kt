package com.snaptask.app.ui.screens.taskeditor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.domain.summary
import com.snaptask.app.ui.components.PhotoImage
import com.snaptask.app.ui.components.PhotoViewerDialog
import com.snaptask.app.ui.icons.AppIcons
import com.snaptask.app.ui.screens.camera.CameraCaptureScreen
import com.snaptask.app.ui.theme.color
import com.snaptask.app.ui.util.formatDateWithYear
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditorScreen(
    onClose: () -> Unit,
    viewModel: TaskEditorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showCamera by rememberSaveable { mutableStateOf(false) }
    var showPhoto by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var pendingVoiceTarget by remember { mutableStateOf(VoiceTarget.TASK) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startVoiceInput(pendingVoiceTarget)
        } else {
            viewModel.onVoicePermissionDenied()
        }
    }

    val startVoiceInput: (VoiceTarget) -> Unit = { target ->
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.startVoiceInput(target)
        } else {
            pendingVoiceTarget = target
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        uri?.let(viewModel::importPhoto)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { onClose() }
    }

    // Запуск из App Shortcuts: сразу открыть микрофон или камеру.
    LaunchedEffect(state.autoStartAction) {
        when (state.autoStartAction) {
            EDITOR_ACTION_VOICE -> {
                startVoiceInput(VoiceTarget.TASK)
                viewModel.consumeAutoStartAction()
            }
            EDITOR_ACTION_PHOTO -> {
                showCamera = true
                viewModel.consumeAutoStartAction()
            }
        }
    }

    if (showCamera) {
        CameraCaptureScreen(
            onCaptured = { file ->
                showCamera = false
                viewModel.onPhotoCaptured(file)
            },
            onClose = { showCamera = false },
            createPhotoFile = viewModel::newPhotoFile,
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text(
                text = if (state.isNew) "Новая задача" else "Задача",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (!state.isNew) {
                IconButton(onClick = { showDeleteDialog = true }) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "Удалить",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
            TextButton(
                onClick = viewModel::save,
                enabled = !state.isSaving,
            ) {
                Text(if (state.isSaving) "Сохраняю…" else "Сохранить")
            }
        }

        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Загрузка…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = state.title,
                onValueChange = viewModel::setTitle,
                label = { Text("Название") },
                placeholder = { Text("Что нужно сделать?") },
                isError = state.titleError != null,
                supportingText = if (state.titleError != null) {
                    { Text(state.titleError!!) }
                } else {
                    null
                },
                trailingIcon = {
                    IconButton(onClick = { startVoiceInput(VoiceTarget.TASK) }) {
                        Icon(
                            AppIcons.Microphone,
                            contentDescription = "Голосовой ввод",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            state.voiceError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            state.adaptiveHint?.let { hint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        AppIcons.AiSparkle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = state.notes,
                onValueChange = viewModel::setNotes,
                label = { Text("Описание") },
                placeholder = { Text("Детали, адрес, сумма…") },
                trailingIcon = {
                    IconButton(
                        onClick = { startVoiceInput(VoiceTarget.DESCRIPTION) },
                        enabled = state.voicePhase == VoicePhase.IDLE,
                    ) {
                        Icon(
                            AppIcons.Microphone,
                            contentDescription = "Добавить описание голосом",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                minLines = 3,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { startVoiceInput(VoiceTarget.TASK) },
                    enabled = !state.isAnalyzingPhoto &&
                        !state.isRecognizing &&
                        state.voicePhase == VoicePhase.IDLE,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        AppIcons.Microphone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Заполнить голосом")
                }
                Text(
                    text = "Офлайн-диктовка GigaAM v3: распознает речь с пунктуацией и заполнит " +
                        "название, описание, срок, категорию, приоритет, повторение и чек-лист. " +
                        "В уже заполненной задаче скажите «добавь в описание кабинет 12», " +
                        "«перенеси на завтра в 10» или «напомни за час до». Микрофон у поля " +
                        "«Описание» просто дописывает туда сказанное.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.voiceNotice?.let { notice ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            AppIcons.AiSparkle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            SectionTitle("Фотография")
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when {
                        state.isPhotoLoading -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(120.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(30.dp))
                            }
                        }

                        state.photoPath != null -> {
                            PhotoImage(
                                path = state.photoPath.orEmpty(),
                                contentScale = ContentScale.Crop,
                                maxDimension = 900,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { showPhoto = true },
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { showPhoto = true }) {
                                    Text("Показать фотографию")
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { showCamera = true }) {
                                    Icon(
                                        AppIcons.PhotoCamera,
                                        contentDescription = "Заменить фотографию",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        galleryLauncher.launch(
                                            PickVisualMediaRequest(
                                                ActivityResultContracts.PickVisualMedia.ImageOnly,
                                            ),
                                        )
                                    },
                                ) {
                                    Icon(
                                        AppIcons.PhotoLibrary,
                                        contentDescription = "Выбрать из галереи",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                IconButton(onClick = viewModel::removePhoto) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Удалить фотографию",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = viewModel::recognizePhoto,
                                enabled = !state.isRecognizing && !state.isAnalyzingPhoto,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (state.isRecognizing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Распознаю текст…")
                                } else {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Распознать текст")
                                }
                            }
                            OutlinedButton(
                                onClick = viewModel::analyzePhoto,
                                enabled = !state.isAnalyzingPhoto && !state.isRecognizing,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (state.isAnalyzingPhoto) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Распознаю и заполняю…")
                                } else {
                                    Icon(
                                        AppIcons.AiSparkle,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Заполнить по фото")
                                }
                            }
                            if (state.isAnalyzingPhoto) {
                                Text(
                                    text = "Простые заметки заполняются сразу, сложные (даты, повторы, списки) — " +
                                        "Qwen3-0.6B; первый запуск может занять до минуты.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        else -> {
                            Text(
                                text = "Снимок или картинка из галереи помогут вспомнить детали. " +
                                    "Фото хранится только на устройстве.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Button(
                                    onClick = { showCamera = true },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        AppIcons.PhotoCamera,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Камера")
                                }
                                OutlinedButton(
                                    onClick = {
                                        galleryLauncher.launch(
                                            PickVisualMediaRequest(
                                                ActivityResultContracts.PickVisualMedia.ImageOnly,
                                            ),
                                        )
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        AppIcons.PhotoLibrary,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Галерея")
                                }
                            }
                        }
                    }

                    state.photoError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            if (state.recognizedText.isNotBlank()) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Распознанный текст",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = state.recognizedText,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = viewModel::applyRecognizedTitle) {
                                Text("В название")
                            }
                            TextButton(onClick = viewModel::applyRecognizedNotes) {
                                Text("В описание")
                            }
                        }
                    }
                }
            }

            state.ocrError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val event = state.aiEvent
            if (event != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                                text = if (event.source == "голос") "Событие из голоса" else "Событие с фото",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (event.title.isNotBlank()) {
                            Text(
                                text = event.title,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        if (event.description.isNotBlank()) {
                            Text(
                                text = event.description,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        val whenText = buildString {
                            event.date?.let { append(formatDateWithYear(it)) }
                            event.time?.let { time ->
                                if (isNotEmpty()) append(" в ")
                                append(time.format(TIME_FORMAT))
                            }
                        }
                        if (whenText.isNotBlank()) {
                            Text(
                                text = "Когда: $whenText",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        val extraParts = buildList {
                            event.categoryName?.let { add("Категория: $it") }
                            event.priority?.let { add("Приоритет: ${it.label}") }
                            if (event.recurrence != RecurrenceUnit.NONE) {
                                add("Повторение: ${event.recurrence.summary(event.date) ?: event.recurrence.label}")
                            }
                        }
                        if (extraParts.isNotEmpty()) {
                            Text(
                                text = extraParts.joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (event.checklist.isNotEmpty()) {
                            Text(
                                text = "Чек-лист",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            event.checklist.forEach { item ->
                                Text(
                                    text = "• $item",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        Text(
                            text = if (event.usedModel) {
                                "Офлайн-анализ · Qwen3-0.6B"
                            } else {
                                "Офлайн-анализ · эвристика"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = viewModel::applyAiTitle) {
                                Text("В название")
                            }
                            TextButton(onClick = viewModel::applyAiNotes) {
                                Text("В описание")
                            }
                        }
                    }
                }
            }

            state.aiError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            SectionTitle("Срок")
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        Icon(
                            Icons.Filled.DateRange,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Дата", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = state.dueDate?.let(::formatDateWithYear) ?: "Без срока",
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (state.dueDate == null) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                        TextButton(onClick = { showDatePicker = true }) {
                            Text(if (state.dueDate == null) "Выбрать" else "Изменить")
                        }
                        if (state.dueDate != null) {
                            IconButton(onClick = { viewModel.setDueDate(null) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Убрать срок")
                            }
                        }
                    }

                    if (state.dueDate != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            Text(
                                text = "Время",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showTimePicker = true }) {
                                Text(state.dueTime.format(TIME_FORMAT))
                            }
                        }
                    }
                }
            }

            SectionTitle("Напоминания")
            Text(
                text = if (state.dueDate == null) {
                    "Сначала выберите дату и время срока — тогда можно будет добавить напоминания заранее."
                } else {
                    "В срок придёт основное напоминание. Дополнительные придут заранее — до трёх."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = (
                    ReminderOffsets.PRESETS.map { it.minutes } +
                        state.reminderOffsets.filter { minutes ->
                            ReminderOffsets.PRESETS.none { it.minutes == minutes }
                        }
                    ).distinct().sortedDescending()
                options.forEach { minutes ->
                    FilterChip(
                        selected = minutes in state.reminderOffsets,
                        enabled = state.dueDate != null,
                        onClick = { viewModel.toggleReminderOffset(minutes) },
                        label = { Text(ReminderOffsets.label(minutes)) },
                    )
                }
            }

            SectionTitle("Приоритет")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TaskPriority.entries.forEach { priority ->
                    FilterChip(
                        selected = state.priority == priority,
                        onClick = { viewModel.setPriority(priority) },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(priority.color(), CircleShape),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(priority.label)
                            }
                        },
                    )
                }
            }

            SectionTitle("Повторение")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RecurrenceUnit.entries.forEach { unit ->
                    FilterChip(
                        selected = state.recurrence == unit,
                        onClick = { viewModel.setRecurrence(unit) },
                        label = { Text(unit.label) },
                    )
                }
            }
            state.recurrence.summary(state.dueDate)?.let { summary ->
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (state.recurrence != RecurrenceUnit.NONE) {
                Text(
                    text = "Повторение идёт от даты срока: выберите день или число в поле «Дата».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionTitle("Категория")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.categoryId == null,
                    onClick = { viewModel.setCategory(null) },
                    label = { Text("Без категории") },
                )
                state.categories.forEach { category ->
                    FilterChip(
                        selected = state.categoryId == category.id,
                        onClick = { viewModel.setCategory(category.id) },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(Color(category.color), CircleShape),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(category.name)
                            }
                        },
                    )
                }
            }

            SectionTitle("Чек-лист")
            if (state.checklist.isEmpty()) {
                Text(
                    text = "Добавьте шаги, чтобы отмечать прогресс по задаче.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.checklist.forEachIndexed { index, item ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = item.isDone,
                        onCheckedChange = { viewModel.setChecklistDone(index, it) },
                    )
                    OutlinedTextField(
                        value = item.text,
                        onValueChange = { viewModel.setChecklistText(index, it) },
                        placeholder = { Text("Пункт") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { viewModel.removeChecklistItem(index) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Удалить пункт")
                    }
                }
            }
            TextButton(onClick = viewModel::addChecklistItem) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Добавить пункт")
            }

            state.errorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showDatePicker) {
        val initialDate = state.dueDate ?: LocalDate.now()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialDate
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            viewModel.setDueDate(
                                Instant.ofEpochMilli(millis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate(),
                            )
                        }
                        showDatePicker = false
                    },
                ) {
                    Text("ОК")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Отмена")
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = state.dueTime.hour,
            initialMinute = state.dueTime.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Время напоминания") },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setDueTime(
                            LocalTime.of(timePickerState.hour, timePickerState.minute),
                        )
                        showTimePicker = false
                    },
                ) {
                    Text("ОК")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Удалить задачу?") },
            text = { Text("Действие нельзя отменить.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.delete()
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showPhoto) {
        state.photoPath?.let { path ->
            PhotoViewerDialog(path = path, onDismiss = { showPhoto = false })
        }
    }

    if (state.showVoiceSheet) {
        VoiceInputSheet(
            phase = state.voicePhase,
            target = state.voiceTarget,
            text = state.voiceText,
            error = state.voiceError,
            onStop = viewModel::stopVoiceInput,
            onRetry = { viewModel.startVoiceInput(state.voiceTarget) },
            onCancel = viewModel::cancelVoiceInput,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
