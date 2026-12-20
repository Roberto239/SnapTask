package com.snaptask.app.ui.screens.taskeditor

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.data.CategoriesRepository
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.data.ShareDraft
import com.snaptask.app.data.ShareDraftStore
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.data.local.TaskWithCategory
import com.snaptask.app.domain.DateUtils
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.ReminderSchedule
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.domain.TaskTitleValidator
import com.snaptask.app.ocr.OcrEngine
import com.snaptask.app.ui.util.formatDateWithYear
import com.snaptask.app.vlm.EventExtraction
import com.snaptask.app.vlm.ExtractionContext
import com.snaptask.app.vlm.SpokenTextNormalizer
import com.snaptask.app.vlm.VlmEngine
import com.snaptask.app.vlm.VoiceEditCommand
import com.snaptask.app.vlm.VoiceEditParser
import com.snaptask.app.voice.GigaAmSpeechRecognizer
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val EDITOR_ACTION_VOICE = "voice"
const val EDITOR_ACTION_PHOTO = "photo"

data class ChecklistDraft(
    val id: Long = 0,
    val text: String = "",
    val isDone: Boolean = false,
)

data class ExtractedEventDraft(
    val title: String = "",
    val description: String = "",
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val categoryName: String? = null,
    val priority: TaskPriority? = null,
    val recurrence: RecurrenceUnit = RecurrenceUnit.NONE,
    val checklist: List<String> = emptyList(),
    val usedModel: Boolean = false,
    val source: String = "фото",
)

enum class VoicePhase { IDLE, LOADING, LISTENING, PROCESSING }

/** Куда попадёт распознанный текст: в разбор задачи или в поле «Описание». */
enum class VoiceTarget { TASK, DESCRIPTION }

data class TaskEditorUiState(
    val isNew: Boolean = true,
    val isLoading: Boolean = true,
    val title: String = "",
    val notes: String = "",
    val categoryId: Long? = null,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val dueDate: LocalDate? = null,
    val dueTime: LocalTime = LocalTime.of(9, 0),
    val recurrence: RecurrenceUnit = RecurrenceUnit.NONE,
    val reminderOffsets: Set<Int> = emptySet(),
    val checklist: List<ChecklistDraft> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val photoPath: String? = null,
    val isPhotoLoading: Boolean = false,
    val photoError: String? = null,
    val recognizedText: String = "",
    val isRecognizing: Boolean = false,
    val ocrError: String? = null,
    val aiEvent: ExtractedEventDraft? = null,
    val isAnalyzingPhoto: Boolean = false,
    val aiError: String? = null,
    val showVoiceSheet: Boolean = false,
    val voiceTarget: VoiceTarget = VoiceTarget.TASK,
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val voiceText: String = "",
    val voiceError: String? = null,
    val voiceNotice: String? = null,
    val autoStartAction: String? = null,
    val adaptiveHint: String? = null,
    val titleError: String? = null,
    val errorMessage: String? = null,
    val isSaving: Boolean = false,
)

sealed interface TaskEditorEvent {
    data object Saved : TaskEditorEvent
    data object Deleted : TaskEditorEvent
    data object Closed : TaskEditorEvent
}

@HiltViewModel
class TaskEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val tasksRepository: TasksRepository,
    private val categoriesRepository: CategoriesRepository,
    private val photoStorage: PhotoStorage,
    private val ocrEngine: OcrEngine,
    private val vlmEngine: VlmEngine,
    private val shareDraftStore: ShareDraftStore,
    private val speechRecognizer: GigaAmSpeechRecognizer,
) : ViewModel() {

    private val taskId: Long = savedStateHandle.get<Long>("taskId") ?: 0L
    // Одноразовый запуск из App Shortcuts: сразу очищаем аргумент, чтобы после
    // восстановления процесса голос/камера не открылись повторно.
    private val launchAction: String = savedStateHandle.get<String>("action").orEmpty().also { action ->
        if (action.isNotEmpty()) savedStateHandle["action"] = ""
    }

    private val _state = MutableStateFlow(TaskEditorUiState(isNew = taskId == 0L))
    val state: StateFlow<TaskEditorUiState> = _state.asStateFlow()

    private val eventsChannel = Channel<TaskEditorEvent>(Channel.BUFFERED)
    val events: Flow<TaskEditorEvent> = eventsChannel.receiveAsFlow()

    private var loadedTask: TaskWithCategory? = null
    private var originalPhotoPath: String? = null
    private val initialLoad = CompletableDeferred<Unit>()
    private var voiceSession = 0
    private var voiceJob: Job? = null

    init {
        viewModelScope.launch {
            categoriesRepository.observeCategories().collect { categories ->
                _state.update { it.copy(categories = categories) }
            }
        }

        viewModelScope.launch {
            try {
                if (taskId == 0L) {
                    _state.update {
                        it.copy(
                            isLoading = false,
                            autoStartAction = launchAction.takeIf { action ->
                                action == EDITOR_ACTION_VOICE || action == EDITOR_ACTION_PHOTO
                            },
                        )
                    }
                    applyAdaptiveDefaults()
                    return@launch
                }

                val task = tasksRepository.observeTask(taskId).first()
                if (task == null) {
                    eventsChannel.send(TaskEditorEvent.Closed)
                    return@launch
                }

                val checklist = tasksRepository.observeChecklist(taskId).first()
                val attachment = tasksRepository.observeAttachments(taskId).first().firstOrNull()
                loadedTask = task
                originalPhotoPath = attachment?.uri
                val due = task.task.dueAt?.let {
                    Instant.ofEpochMilli(it).atZone(DateUtils.zone)
                }

                _state.update {
                    it.copy(
                        isNew = false,
                        isLoading = false,
                        title = task.task.title,
                        notes = task.task.notes,
                        categoryId = task.task.categoryId,
                        priority = TaskPriority.fromValue(task.task.priority),
                        dueDate = due?.toLocalDate(),
                        dueTime = due?.toLocalTime() ?: LocalTime.of(9, 0),
                        recurrence = RecurrenceUnit.fromValue(task.task.recurrenceUnit),
                        reminderOffsets = ReminderOffsets.parse(task.task.reminderOffsets),
                        checklist = checklist.map { item ->
                            ChecklistDraft(id = item.id, text = item.text, isDone = item.isDone)
                        },
                        photoPath = attachment?.uri,
                        recognizedText = task.task.recognizedText,
                    )
                }
            } finally {
                initialLoad.complete(Unit)
            }
        }
    }

    init {
        viewModelScope.launch {
            initialLoad.await()
            shareDraftStore.draft.collect { draft ->
                if (draft == null) return@collect
                if (taskId != 0L) return@collect
                shareDraftStore.consume()
                applyShareDraft(draft)
            }
        }
    }

    fun setTitle(value: String) {
        _state.update { it.copy(title = value, titleError = null) }
    }

    fun setNotes(value: String) {
        _state.update { it.copy(notes = value) }
    }

    fun onVoicePermissionDenied() {
        _state.update {
            it.copy(voiceError = "Без доступа к микрофону голосовой ввод недоступен")
        }
    }

    /**
     * Запускает офлайн-распознавание GigaAM и затем гибридный разбор сказанного.
     * При [VoiceTarget.DESCRIPTION] распознанный текст дописывается в «Описание»
     * (или применяется команда вроде «очисти описание») без разбора задачи.
     */
    fun startVoiceInput(target: VoiceTarget = VoiceTarget.TASK) {
        if (_state.value.voicePhase != VoicePhase.IDLE || voiceJob?.isActive == true) return
        if (!speechRecognizer.hasPermission()) {
            onVoicePermissionDenied()
            return
        }
        Log.i(TAG, "Voice input start target=$target")
        val session = ++voiceSession
        _state.update {
            it.copy(
                showVoiceSheet = true,
                voiceTarget = target,
                voicePhase = VoicePhase.LOADING,
                voiceText = "",
                voiceError = null,
            )
        }
        voiceJob = viewModelScope.launch {
            try {
                val spoken = speechRecognizer.recognize(
                    onReady = {
                        if (session == voiceSession) {
                            _state.update { state ->
                                if (state.voicePhase == VoicePhase.LOADING) {
                                    state.copy(voicePhase = VoicePhase.LISTENING)
                                } else {
                                    state
                                }
                            }
                        }
                    },
                    onPartial = { partial ->
                        if (session == voiceSession && partial.isNotBlank()) {
                            _state.update { state ->
                                if (state.voicePhase == VoicePhase.LOADING ||
                                    state.voicePhase == VoicePhase.LISTENING
                                ) {
                                    state.copy(voicePhase = VoicePhase.LISTENING, voiceText = partial)
                                } else {
                                    state
                                }
                            }
                        }
                    },
                    onDecoding = {
                        if (session == voiceSession) {
                            _state.update { state ->
                                if (state.voicePhase == VoicePhase.LISTENING) {
                                    state.copy(
                                        voicePhase = VoicePhase.PROCESSING,
                                        voiceText = "",
                                        voiceError = null,
                                    )
                                } else {
                                    state
                                }
                            }
                        }
                    },
                )
                if (session != voiceSession) return@launch
                val text = spoken.trim()
                if (text.isBlank()) {
                    _state.update {
                        it.copy(
                            voicePhase = VoicePhase.IDLE,
                            voiceText = "",
                            voiceError = "Не удалось распознать речь. Попробуйте ещё раз.",
                        )
                    }
                    return@launch
                }
                val normalized = SpokenTextNormalizer.normalize(text).trim().ifBlank { text }
                _state.update {
                    it.copy(
                        voicePhase = VoicePhase.PROCESSING,
                        voiceText = normalized,
                        voiceError = null,
                    )
                }
                processVoiceText(session, normalized, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice recognition failed", e)
                if (session == voiceSession) {
                    _state.update {
                        it.copy(
                            voicePhase = VoicePhase.IDLE,
                            voiceError = e.message ?: "Не удалось распознать речь",
                        )
                    }
                }
            } finally {
                if (session == voiceSession) voiceJob = null
            }
        }
    }

    /** Ручная остановка записи: уже сказанное сразу уходит на распознавание. */
    fun stopVoiceInput() {
        when (_state.value.voicePhase) {
            VoicePhase.LISTENING -> speechRecognizer.stop()
            VoicePhase.LOADING -> cancelVoiceInput()
            else -> Unit
        }
    }

    /** Закрытие шита или отмена: аудио и разбор прерываются без применения полей. */
    fun cancelVoiceInput() {
        voiceSession++
        speechRecognizer.cancel()
        voiceJob?.cancel()
        voiceJob = null
        _state.update {
            it.copy(
                showVoiceSheet = false,
                voiceTarget = VoiceTarget.TASK,
                voicePhase = VoicePhase.IDLE,
                voiceText = "",
                voiceError = null,
            )
        }
    }

    private suspend fun processVoiceText(
        session: Int,
        text: String,
        target: VoiceTarget = VoiceTarget.TASK,
    ) {
        try {
            val today = LocalDate.now()
            val current = _state.value
            val command = VoiceEditParser.parse(text, today)
            Log.i(TAG, "Voice input text target=$target: «$text»")

            // Микрофон у поля «Описание»: распознанный текст сразу дописывается
            // в описание; команды «очисти описание» / «измени описание на…»
            // тоже понимаем. Задачу при этом не разбираем.
            if (target == VoiceTarget.DESCRIPTION) {
                if (session != voiceSession) return
                _state.update { state ->
                    val (next, notice) = if (command != null && command.hasDescriptionChanges) {
                        applyVoiceEdit(state, command, today)
                    } else {
                        state.copy(notes = appendDescription(state.notes, text)) to
                            "Голосом добавлено в описание"
                    }
                    next.copy(
                        showVoiceSheet = false,
                        voiceTarget = VoiceTarget.TASK,
                        voicePhase = VoicePhase.IDLE,
                        voiceText = "",
                        voiceError = null,
                        voiceNotice = notice,
                    )
                }
                return
            }

            // Команды редактирования понимаем только для уже заполненной задачи,
            // чтобы «напомни завтра в 10 позвонить маме» в пустой форме не осталось
            // без названия. Команды про описание работают и в пустой форме.
            val hasContent = current.title.isNotBlank() ||
                (!current.isNew && (current.dueDate != null || current.notes.isNotBlank()))
            if (command != null && command.hasChanges && (hasContent || command.hasDescriptionChanges)) {
                if (session != voiceSession) return
                _state.update { state ->
                    val (updated, notice) = applyVoiceEdit(state, command, today)
                    updated.copy(
                        showVoiceSheet = false,
                        voiceTarget = VoiceTarget.TASK,
                        voicePhase = VoicePhase.IDLE,
                        voiceText = "",
                        voiceError = null,
                        voiceNotice = notice,
                    )
                }
                return
            }
            val result = vlmEngine.extractEvent(
                ocrText = text,
                context = ExtractionContext(
                    categories = _state.value.categories.map { it.name },
                    today = today,
                ),
            )
            if (session != voiceSession) return
            _state.update { state ->
                applyExtraction(state, result, source = "голос").copy(
                    showVoiceSheet = false,
                    voiceTarget = VoiceTarget.TASK,
                    voicePhase = VoicePhase.IDLE,
                    voiceText = "",
                    voiceError = null,
                    voiceNotice = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Voice analysis failed", e)
            if (session == voiceSession) {
                _state.update {
                    it.copy(
                        voicePhase = VoicePhase.IDLE,
                        voiceError = e.message ?: "Не удалось разобрать сказанное",
                    )
                }
            }
        }
    }

    fun setCategory(categoryId: Long?) {
        _state.update { it.copy(categoryId = categoryId) }
    }

    fun setPriority(priority: TaskPriority) {
        _state.update { it.copy(priority = priority) }
    }

    fun setDueDate(date: LocalDate?) {
        _state.update { it.copy(dueDate = date) }
    }

    fun setDueTime(time: LocalTime) {
        _state.update { it.copy(dueTime = time) }
    }

    fun setRecurrence(recurrence: RecurrenceUnit) {
        _state.update { current ->
            val date = current.dueDate ?: defaultAnchorDate(recurrence)
            val adjusted = if (recurrence == RecurrenceUnit.WEEKDAYS && date != null &&
                isWeekend(date.dayOfWeek)
            ) {
                ReminderSchedule.firstWeekdayOnOrAfter(date)
            } else {
                date
            }
            current.copy(recurrence = recurrence, dueDate = adjusted)
        }
    }

    private fun isWeekend(day: DayOfWeek): Boolean =
        day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY

    /** Включает или выключает дополнительное напоминание за [minutes] минут до срока. */
    fun toggleReminderOffset(minutes: Int) {
        if (minutes !in 1..ReminderOffsets.MAX_OFFSET_MINUTES) return
        _state.update { current ->
            val updated = if (minutes in current.reminderOffsets) {
                current.reminderOffsets - minutes
            } else {
                current.reminderOffsets + minutes
            }
            current.copy(reminderOffsets = updated)
        }
    }

    fun consumeAutoStartAction() {
        _state.update { if (it.autoStartAction == null) it else it.copy(autoStartAction = null) }
    }

    private fun defaultAnchorDate(recurrence: RecurrenceUnit): LocalDate? = when (recurrence) {
        RecurrenceUnit.NONE -> null
        RecurrenceUnit.WEEKDAYS -> ReminderSchedule.firstWeekdayOnOrAfter(LocalDate.now())
        else -> LocalDate.now()
    }

    private fun applyVoiceEdit(
        state: TaskEditorUiState,
        command: VoiceEditCommand,
        today: LocalDate,
    ): Pair<TaskEditorUiState, String> {
        val changes = ArrayList<String>()
        var date = command.date ?: state.dueDate
        val time = command.time ?: state.dueTime
        var recurrence = state.recurrence

        command.recurrence?.let {
            recurrence = it
            changes += "повторение: ${it.label}"
        }
        if (command.clearRecurrence) {
            recurrence = RecurrenceUnit.NONE
            changes += "повторение убрано"
        }
        if (command.date != null) {
            changes += "дата: ${formatDateWithYear(command.date)}"
        }
        if (command.recurrence != null && date == null) {
            date = when (command.recurrence) {
                RecurrenceUnit.WEEKDAYS -> ReminderSchedule.firstWeekdayOnOrAfter(today)
                else -> today
            }
            changes += "дата: ${formatDateWithYear(date)}"
        }
        if (command.time != null && date == null) {
            date = today
            changes += "дата: ${formatDateWithYear(today)}"
        }
        if (date != null && recurrence == RecurrenceUnit.WEEKDAYS && isWeekend(date.dayOfWeek)) {
            date = ReminderSchedule.firstWeekdayOnOrAfter(date)
        }
        if (command.time != null) {
            changes += "время: ${command.time.format(TIME_FORMAT)}"
        }

        var offsets = state.reminderOffsets
        command.addOffsetMinutes?.let { minutes ->
            offsets = offsets + minutes
            changes += "напоминание ${ReminderOffsets.labelLower(minutes)} до срока"
        }
        command.removeOffsetMinutes?.let { minutes ->
            offsets = offsets - minutes
            changes += "убрано напоминание ${ReminderOffsets.labelLower(minutes)} до срока"
        }
        if (command.clearOffsets) {
            offsets = emptySet()
            changes += "дополнительные напоминания убраны"
        }

        val title = command.title?.take(TaskTitleValidator.MAX_LENGTH) ?: state.title
        command.title?.let { changes += "название: $title" }

        var notes = state.notes.take(MAX_NOTES_LENGTH)
        command.description?.let { value ->
            notes = value.take(MAX_NOTES_LENGTH)
            changes += if (notes.isBlank()) "описание очищено" else "описание изменено"
        }
        command.appendDescription?.let { addition ->
            notes = appendDescription(notes, addition).take(MAX_NOTES_LENGTH)
            changes += "описание дополнено"
        }
        if (command.clearDescription && notes.isNotBlank()) {
            notes = ""
            changes += "описание очищено"
        }

        val updated = state.copy(
            title = title,
            notes = notes,
            dueDate = date,
            dueTime = time,
            recurrence = recurrence,
            reminderOffsets = offsets,
            titleError = null,
        )
        val notice = if (changes.isEmpty()) {
            "Голосовая команда не изменила задачу"
        } else {
            "Голосом: " + changes.joinToString(", ")
        }
        return updated to notice
    }

    fun addChecklistItem() {
        _state.update { it.copy(checklist = it.checklist + ChecklistDraft()) }
    }

    fun setChecklistText(index: Int, text: String) {
        _state.update { current ->
            current.copy(
                checklist = current.checklist.mapIndexed { i, item ->
                    if (i == index) item.copy(text = text) else item
                },
            )
        }
    }

    fun setChecklistDone(index: Int, done: Boolean) {
        _state.update { current ->
            current.copy(
                checklist = current.checklist.mapIndexed { i, item ->
                    if (i == index) item.copy(isDone = done) else item
                },
            )
        }
    }

    fun removeChecklistItem(index: Int) {
        _state.update { current ->
            current.copy(
                checklist = current.checklist.filterIndexed { i, _ -> i != index },
            )
        }
    }

    fun newPhotoFile(): File = photoStorage.newPhotoFile()

    fun onPhotoCaptured(file: File) {
        applyPhoto(file.absolutePath)
    }

    fun importPhoto(uri: Uri) {
        if (_state.value.isPhotoLoading) return
        viewModelScope.launch {
            _state.update { it.copy(isPhotoLoading = true, photoError = null) }
            try {
                val file = photoStorage.importFromUri(uri)
                applyPhoto(file.absolutePath)
            } catch (e: Exception) {
                _state.update {
                    it.copy(photoError = e.message ?: "Не удалось добавить фотографию")
                }
            } finally {
                _state.update { it.copy(isPhotoLoading = false) }
            }
        }
    }

    fun removePhoto() {
        val current = _state.value.photoPath
        if (current != null && current != originalPhotoPath) {
            photoStorage.delete(current)
        }
        _state.update { it.copy(photoPath = null, photoError = null, aiEvent = null, aiError = null) }
    }

    private fun applyPhoto(path: String) {
        val previous = _state.value.photoPath
        if (previous != null && previous != originalPhotoPath && previous != path) {
            photoStorage.delete(previous)
        }
        _state.update {
            it.copy(
                photoPath = path,
                photoError = null,
                recognizedText = "",
                ocrError = null,
                aiEvent = null,
                aiError = null,
            )
        }
    }

    fun recognizePhoto() {
        val path = _state.value.photoPath ?: return
        if (_state.value.isRecognizing) return
        viewModelScope.launch {
            _state.update { it.copy(isRecognizing = true, ocrError = null) }
            try {
                val result = ocrEngine.recognize(path)
                _state.update { current ->
                    if (current.photoPath != path) {
                        current.copy(isRecognizing = false)
                    } else if (result.isEmpty) {
                        current.copy(
                            isRecognizing = false,
                            ocrError = "Не удалось найти текст на фотографии",
                        )
                    } else {
                        val lines = result.text.lines().filter { it.isNotBlank() }
                        val autoTitle = if (current.title.isBlank()) {
                            lines.firstOrNull()?.take(TaskTitleValidator.MAX_LENGTH).orEmpty()
                        } else {
                            current.title
                        }
                        val autoNotes = if (current.notes.isBlank() && lines.size > 1) {
                            lines.drop(1).joinToString("\n")
                        } else {
                            current.notes
                        }
                        current.copy(
                            isRecognizing = false,
                            recognizedText = result.text,
                            title = autoTitle,
                            notes = autoNotes,
                            titleError = null,
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isRecognizing = false,
                        ocrError = e.message ?: "Не удалось распознать текст",
                    )
                }
            }
        }
    }

    fun applyRecognizedTitle() {
        val firstLine = _state.value.recognizedText
            .lines()
            .firstOrNull { it.isNotBlank() }
            ?: return
        _state.update {
            it.copy(
                title = firstLine.take(TaskTitleValidator.MAX_LENGTH),
                titleError = null,
            )
        }
    }

    fun applyRecognizedNotes() {
        val text = _state.value.recognizedText
        if (text.isBlank()) return
        _state.update { it.copy(notes = text) }
    }

    fun analyzePhoto() {
        val path = _state.value.photoPath ?: return
        val current = _state.value
        if (current.isAnalyzingPhoto || current.isRecognizing) return
        viewModelScope.launch {
            _state.update { it.copy(isAnalyzingPhoto = true, aiError = null, ocrError = null) }
            try {
                val ocrText = current.recognizedText.ifBlank {
                    val ocr = ocrEngine.recognize(path)
                    _state.update { state ->
                        if (state.photoPath != path) state
                        else state.copy(recognizedText = ocr.text, ocrError = null)
                    }
                    ocr.text
                }
                if (ocrText.isBlank()) {
                    _state.update { state ->
                        if (state.photoPath != path) state.copy(isAnalyzingPhoto = false)
                        else state.copy(
                            isAnalyzingPhoto = false,
                            aiError = "На фото не найден текст для анализа",
                        )
                    }
                    return@launch
                }
                val result = vlmEngine.extractEvent(
                    ocrText = ocrText,
                    context = ExtractionContext(
                        categories = _state.value.categories.map { it.name },
                        today = LocalDate.now(),
                    ),
                )
                _state.update { state ->
                    if (state.photoPath != path) {
                        state.copy(isAnalyzingPhoto = false)
                    } else {
                        applyExtraction(state, result, source = "фото")
                            .copy(isAnalyzingPhoto = false)
                    }
                }
            } catch (e: Exception) {
                Log.e("SnapTaskEditor", "Photo analysis failed", e)
                _state.update { state ->
                    if (state.photoPath != path) {
                        state.copy(isAnalyzingPhoto = false)
                    } else {
                        state.copy(
                            isAnalyzingPhoto = false,
                            aiError = e.message ?: "Не удалось проанализировать фотографию",
                        )
                    }
                }
            }
        }
    }

    fun applyAiTitle() {
        val title = _state.value.aiEvent?.title?.trim().orEmpty()
        if (title.isBlank()) return
        _state.update {
            it.copy(
                title = title.take(TaskTitleValidator.MAX_LENGTH),
                titleError = null,
            )
        }
    }

    fun applyAiNotes() {
        val description = _state.value.aiEvent?.description?.trim().orEmpty()
        if (description.isBlank()) return
        _state.update { state ->
            val notes = if (state.notes.isBlank()) {
                description
            } else {
                state.notes.trimEnd() + "\n\n" + description
            }
            state.copy(notes = notes)
        }
    }

    /** Применяет все поля, извлечённые из фото или голоса, не затирая ручные правки. */
    private fun applyExtraction(
        state: TaskEditorUiState,
        result: EventExtraction,
        source: String,
    ): TaskEditorUiState {
        val draft = ExtractedEventDraft(
            title = result.title,
            description = result.description,
            date = result.date,
            time = result.time,
            categoryName = result.category,
            priority = result.priority,
            recurrence = result.recurrence,
            checklist = result.checklist,
            usedModel = result.usedModel,
            source = source,
        )
        val categoryId = result.category
            ?.let { name -> state.categories.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id }
            ?: state.categoryId
        val priority = result.priority ?: state.priority
        val recurrence = if (result.recurrence != RecurrenceUnit.NONE) {
            result.recurrence
        } else {
            state.recurrence
        }
        val checklist = mergeChecklist(state.checklist, result.checklist)
        return state.copy(
            aiEvent = draft,
            title = result.title.ifBlank { state.title },
            notes = mergeDescription(state.notes, result.description),
            dueDate = result.date ?: state.dueDate,
            dueTime = result.time ?: state.dueTime,
            categoryId = categoryId,
            priority = priority,
            recurrence = recurrence,
            checklist = checklist,
            titleError = null,
        )
    }

    /** Дописывает текст в описание с новой строки, не теряя уже введённое. */
    private fun appendDescription(existing: String, addition: String): String {
        val extra = addition.trim()
        if (extra.isEmpty()) return existing
        val current = existing.trimEnd()
        return if (current.isBlank()) extra else "$current\n$extra"
    }

    /** Описание из фото/голоса дополняет уже заполненное поле, а не затирает его. */
    private fun mergeDescription(existing: String, addition: String): String {
        val extra = addition.trim()
        if (extra.isEmpty()) return existing
        val current = existing.trimEnd()
        if (current.isBlank()) return extra
        if (current.contains(extra, ignoreCase = true)) return existing
        return "$current\n$extra"
    }

    private fun mergeChecklist(
        existing: List<ChecklistDraft>,
        items: List<String>,
    ): List<ChecklistDraft> {
        if (items.isEmpty()) return existing
        val seen = existing
            .map { it.text.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        val additions = items.mapNotNull { raw ->
            val text = raw.trim()
            if (text.isEmpty() || !seen.add(text.lowercase())) {
                null
            } else {
                ChecklistDraft(text = text)
            }
        }
        return existing + additions
    }

    private suspend fun applyAdaptiveDefaults() {
        val active = tasksRepository.observeTasks().first().filter { !it.task.isCompleted }
        if (active.isEmpty()) return

        val priority = active
            .groupingBy { it.task.priority }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?.let { TaskPriority.fromValue(it) }
        val knownCategories = categoriesRepository.observeCategories().first().map { it.id }.toSet()
        val categoryId = active
            .mapNotNull { it.task.categoryId }
            .filter { it in knownCategories }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
        val lastDue = active
            .filter { it.task.dueAt != null }
            .maxByOrNull { it.task.updatedAt }
        val dueTime = lastDue?.let {
            Instant.ofEpochMilli(it.task.dueAt!!).atZone(DateUtils.zone).toLocalTime()
        }

        if (priority == null && categoryId == null && dueTime == null) return
        _state.update { current ->
            if (!current.isNew || current.title.isNotBlank()) {
                current
            } else {
                current.copy(
                    priority = priority ?: current.priority,
                    categoryId = categoryId ?: current.categoryId,
                    dueTime = dueTime ?: current.dueTime,
                    adaptiveHint = "Приоритет, категория и время подстроены под ваши задачи",
                )
            }
        }
    }

    private suspend fun applyShareDraft(draft: ShareDraft) {
        draft.text?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val titleLine = lines.firstOrNull().orEmpty().take(TaskTitleValidator.MAX_LENGTH)
            val notesText = if (lines.size > 1) lines.drop(1).joinToString("\n") else ""
            _state.update { current ->
                if (current.title.isBlank()) {
                    current.copy(
                        title = titleLine,
                        notes = if (current.notes.isBlank()) notesText else current.notes,
                        titleError = null,
                    )
                } else {
                    current.copy(
                        notes = listOf(current.notes, text)
                            .filter { it.isNotBlank() }
                            .joinToString("\n\n"),
                    )
                }
            }
        }

        draft.imageUri?.let { uriString ->
            _state.update { it.copy(isPhotoLoading = true, photoError = null) }
            try {
                val file = photoStorage.importFromUri(Uri.parse(uriString))
                applyPhoto(file.absolutePath)
            } catch (e: Exception) {
                _state.update {
                    it.copy(photoError = e.message ?: "Не удалось добавить фотографию из другого приложения")
                }
            } finally {
                _state.update { it.copy(isPhotoLoading = false) }
            }
        }
    }

    fun save() {
        val current = _state.value
        if (current.isSaving) return

        if (!TaskTitleValidator.isValid(current.title)) {
            _state.update {
                it.copy(titleError = "Введите название (до ${TaskTitleValidator.MAX_LENGTH} символов)")
            }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            try {
                val previous = loadedTask?.task
                val dueAt = current.dueDate?.let { date ->
                    date.atTime(current.dueTime)
                        .atZone(DateUtils.zone)
                        .toInstant()
                        .toEpochMilli()
                }

                val task = TaskEntity(
                    id = taskId,
                    title = TaskTitleValidator.normalize(current.title),
                    notes = current.notes.trim(),
                    categoryId = current.categoryId,
                    priority = current.priority.value,
                    isCompleted = previous?.isCompleted ?: false,
                    completedAt = previous?.completedAt,
                    dueAt = dueAt,
                    createdAt = previous?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    recognizedText = current.recognizedText,
                    recurrenceUnit = current.recurrence.value,
                    reminderOffsets = ReminderOffsets.format(current.reminderOffsets),
                )

                val checklist = current.checklist
                    .filter { it.text.isNotBlank() }
                    .map { item ->
                        ChecklistItemEntity(
                            taskId = taskId,
                            text = item.text.trim(),
                            isDone = item.isDone,
                        )
                    }

                val savedTaskId = tasksRepository.saveTask(task, checklist)
                syncPhoto(savedTaskId)
                eventsChannel.send(TaskEditorEvent.Saved)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = e.message ?: "Не удалось сохранить задачу",
                    )
                }
            }
        }
    }

    fun delete() {
        if (taskId == 0L) {
            viewModelScope.launch { eventsChannel.send(TaskEditorEvent.Closed) }
            return
        }
        viewModelScope.launch {
            tasksRepository.deleteTask(taskId)
            eventsChannel.send(TaskEditorEvent.Deleted)
        }
    }

    private suspend fun syncPhoto(savedTaskId: Long) {
        val currentPath = _state.value.photoPath
        if (currentPath == originalPhotoPath) return

        if (currentPath != null) {
            tasksRepository.replaceAttachment(savedTaskId, currentPath)
        } else {
            tasksRepository.clearAttachments(savedTaskId)
        }
        photoStorage.delete(originalPhotoPath)
        originalPhotoPath = currentPath
    }

    override fun onCleared() {
        voiceSession++
        speechRecognizer.cancel()
        voiceJob?.cancel()
        val pendingPath = _state.value.photoPath
        if (pendingPath != null && pendingPath != originalPhotoPath) {
            photoStorage.delete(pendingPath)
        }
        super.onCleared()
    }

    private companion object {
        const val TAG = "SnapTaskEditor"
        const val MAX_NOTES_LENGTH = 4000
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
