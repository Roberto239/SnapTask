package com.snaptask.app.ui.screens.taskeditor

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.snaptask.app.ai.AiAnalyzer
import com.snaptask.app.data.CaptureTools
import com.snaptask.app.data.CategoriesRepository
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.data.ShareDraft
import com.snaptask.app.data.ShareDraftStore
import com.snaptask.app.data.TaskEdits
import com.snaptask.app.data.TasksRepository
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.DateUtils
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.ReminderSchedule
import com.snaptask.app.domain.ScheduleHint
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.domain.TaskTitleValidator
import com.snaptask.app.ocr.OcrEngine
import com.snaptask.app.study.ImportedClass
import com.snaptask.app.study.ScheduleImporter
import com.snaptask.app.study.StudySchedule
import com.snaptask.app.ui.util.formatDateWithYear
import com.snaptask.app.vlm.ChecklistExtractor
import com.snaptask.app.vlm.EventExtraction
import com.snaptask.app.vlm.ExtractionContext
import com.snaptask.app.vlm.SpokenTextNormalizer
import com.snaptask.app.vlm.VlmEngine
import com.snaptask.app.vlm.VoiceEditCommand
import com.snaptask.app.vlm.VoiceEditParser
import com.snaptask.app.voice.GigaAmSpeechRecognizer
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface TaskEditorEvent {
    data object Close : TaskEditorEvent
    data class Share(val intent: Intent, val askSent: Boolean) : TaskEditorEvent
}

@HiltViewModel
class TaskEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val tasks: TasksRepository,
    categories: CategoriesRepository,
    private val edits: TaskEdits,
    private val files: PhotoStorage,
    private val tools: CaptureTools,
    private val ocr: OcrEngine,
    private val vlm: VlmEngine,
    private val ai: AiAnalyzer,
    private val importer: ScheduleImporter,
    private val drafts: ShareDraftStore,
    private val speech: GigaAmSpeechRecognizer,
) : ViewModel() {
    private val id = savedStateHandle.get<Long>("taskId") ?: 0L
    private val action = savedStateHandle.get<String>("action").orEmpty().also { savedStateHandle["action"] = "" }
    private val _state = MutableStateFlow(TaskEditorUiState(isNew = id == 0L))
    val state = _state.asStateFlow()
    private val channel = Channel<TaskEditorEvent>(Channel.BUFFERED)
    val events = channel.receiveAsFlow()
    private var original: TaskEntity? = null
    private var originalPhoto: String? = null
    private var originalVoice: String? = null
    private var undo: TaskEditorUiState? = null
    private var existing = emptyList<TaskEntity>()
    private var voiceJob: Job? = null
    private var voiceSession = 0
    private var operation: Job? = null

    init {
        viewModelScope.launch {
            categories.observeCategories().collect { list -> _state.update { it.copy(categories = list) } }
        }
        viewModelScope.launch {
            try {
                if (id == 0L) {
                    val active = tasks.observeTasks().first().map { it.task }.filterNot { it.isCompleted }
                    val time = active.filter { it.dueAt != null }.maxByOrNull { it.updatedAt }
                        ?.dueAt?.let { Instant.ofEpochMilli(it).atZone(DateUtils.zone).toLocalTime() }
                    val category = active.mapNotNull { it.categoryId }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                    val priority = active.groupingBy { it.priority }.eachCount().maxByOrNull { it.value }?.key
                    _state.update {
                        it.copy(
                            isLoading = false,
                            autoStartAction = action.takeIf { a -> a == EDITOR_ACTION_VOICE || a == EDITOR_ACTION_PHOTO },
                            categoryId = category, priority = priority?.let(TaskPriority::fromValue) ?: it.priority,
                            dueTime = time ?: it.dueTime,
                        )
                    }
                    if (action == "share") drafts.draft.value?.let {
                        drafts.consume()
                        importShared(it)
                    }
                } else {
                    val task = tasks.getTask(id)?.task ?: return@launch channel.send(TaskEditorEvent.Close)
                    val list = tasks.observeChecklist(id).first()
                    original = task
                    originalVoice = task.voicePath
                    originalPhoto = tasks.observeAttachments(id).first().firstOrNull()?.uri
                    _state.update { it.withTask(task, list, originalPhoto) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(isLoading = false, errorMessage = "Не удалось открыть задачу") }
            }
        }
    }

    private fun edit(block: (TaskEditorUiState) -> TaskEditorUiState) {
        if (state.value.isSaving) return
        undo = null
        _state.update { block(it).copy(canUndo = false, notice = null, errorMessage = null) }
    }

    private fun suggest(message: String, block: (TaskEditorUiState) -> TaskEditorUiState) {
        val before = state.value.copy(showVoiceSheet = false, voicePhase = VoicePhase.IDLE,
            voiceText = "", voiceError = null, review = emptyList(), canUndo = false, progress = null)
        val next = block(before)
        undo = before
        _state.value = next.copy(canUndo = true, notice = message, errorMessage = null)
    }

    fun undoFill() {
        val old = undo ?: return
        _state.update { old.copy(categories = it.categories, notice = "Изменения отменены") }
        undo = null
    }

    fun setTitle(value: String) = edit { it.copy(title = value, titleError = null) }
    fun setNotes(value: String) = edit { it.copy(notes = value) }
    fun setPriority(value: TaskPriority) = edit { it.copy(priority = value) }
    fun setCategory(id: Long?) = edit { it.copy(categoryId = id) }
    fun setDueDate(date: LocalDate?) = edit {
        if (date == null) it.copy(dueDate = null, recurrence = RecurrenceUnit.NONE, until = null,
            endTime = null, reminderOffsets = emptySet(), escalationMinutes = 0)
        else it.copy(dueDate = date)
    }
    fun setDueTime(time: LocalTime) = edit { it.copy(dueTime = time) }
    fun setEndTime(time: LocalTime?) = edit { it.copy(endTime = time) }
    fun setUntil(date: LocalDate?) = edit { it.copy(until = date) }
    fun setEscalation(minutes: Int) = edit { it.copy(escalationMinutes = minutes) }
    fun consumeAutoStartAction() = _state.update { it.copy(autoStartAction = null) }
    fun clearMessage() = _state.update { it.copy(errorMessage = null) }
    fun reportError(message: String) = _state.update { it.copy(errorMessage = message) }
    fun markShared() = edit { it.copy(sharedAt = System.currentTimeMillis()) }

    fun setRecurrence(value: RecurrenceUnit) = edit {
        val date = it.dueDate ?: LocalDate.now()
        it.copy(
            recurrence = value,
            dueDate = when (value) {
                RecurrenceUnit.NONE -> it.dueDate
                RecurrenceUnit.WEEKDAYS -> ReminderSchedule.firstWeekdayOnOrAfter(date)
                else -> date
            },
            until = it.until.takeUnless { value == RecurrenceUnit.NONE },
        )
    }

    fun setTemplate(template: String) = suggest("Шаблон: $template") { current ->
        val study = current.categories.firstOrNull { it.name.equals("Учёба", true) }?.id
        when (template) {
            "Пара" -> current.copy(categoryId = study ?: current.categoryId,
                dueDate = current.dueDate ?: LocalDate.now(), recurrence = RecurrenceUnit.WEEKLY,
                reminderOffsets = setOf(15))
            "Дедлайн" -> current.copy(categoryId = study ?: current.categoryId,
                dueDate = current.dueDate ?: LocalDate.now().plusDays(1), priority = TaskPriority.HIGH,
                recurrence = RecurrenceUnit.NONE, until = null, reminderOffsets = setOf(1440, 60))
            else -> current.copy(
                title = current.title.ifBlank { "$template: " },
                dueDate = current.dueDate ?: LocalDate.now(), recurrence = RecurrenceUnit.YEARLY,
                until = null, reminderOffsets = setOf(7 * 1440),
            )
        }
    }

    fun toggleReminderOffset(minutes: Int) {
        if (minutes !in 1..ReminderOffsets.MAX_OFFSET_MINUTES) return
        val offsets = state.value.reminderOffsets
        if (minutes !in offsets && offsets.size >= ReminderOffsets.MAX_EXTRA_REMINDERS) {
            return reportError("Можно выбрать до трёх дополнительных напоминаний")
        }
        edit { it.copy(reminderOffsets = if (minutes in offsets) offsets - minutes else offsets + minutes) }
    }

    fun setEarlyDays(days: Int) = edit {
        it.copy(reminderOffsets = (it.reminderOffsets.filter { m -> m < 1440 }.take(2) + days * 1440).toSet())
    }

    fun applyHint(hint: ScheduleHint) {
        if (hint.date == null && state.value.dueDate == null) return reportError("Сначала выберите дату срока")
        suggest("Дата и напоминания обновлены") { current ->
            current.copy(
                dueDate = hint.date ?: current.dueDate, dueTime = hint.time ?: current.dueTime,
                title = hint.remainingTitle.ifBlank { current.title },
                reminderOffsets = current.reminderOffsets + listOfNotNull(hint.offsetMinutes),
            )
        }
    }

    fun addChecklistItem() = edit { it.copy(checklist = it.checklist + ChecklistDraft()) }

    /** Photo-to-checklist: only a real list structure counts, and the user can undo the fill. */
    fun checklistFromPhoto() = runAction("Ищу список на фото…") {
        val path = state.value.photoPath ?: return@runAction
        val text = layout(path)
        val found = ChecklistExtractor.extractTextList(text).items
        require(found.isNotEmpty()) { "На фото не найден список. Добавьте пункты вручную." }
        val existingItems = state.value.checklist.map { it.text.trim().lowercase() }.toSet()
        val fresh = found.filter { it.trim().lowercase() !in existingItems }
        require(fresh.isNotEmpty()) { "Пункты с фото уже есть в чек-листе" }
        suggest("Добавлено в чек-лист: ${fresh.size}") { current ->
            current.copy(checklist = current.checklist + fresh.map { ChecklistDraft(it) })
        }
    }

    fun changeItem(index: Int, item: ChecklistDraft?) = edit { current ->
        current.copy(checklist = current.checklist.mapIndexedNotNull { i, old -> if (index == i) item else old })
    }

    fun setVoicePath(path: String?) {
        val previous = state.value.voicePath
        if (previous != originalVoice && previous != path) files.deleteRecording(previous)
        edit { it.copy(voicePath = path) }
    }

    fun newPhotoFile(): File = files.newPhotoFile()
    fun onPhotoCaptured(file: File) = setPhoto(file.absolutePath)
    fun removePhoto() = setPhoto(null)
    private fun setPhoto(path: String?) {
        val old = state.value.photoPath
        if (old != null && old != originalPhoto && old != path) files.delete(old)
        edit { it.copy(photoPath = path, recognizedText = "", photoReading = null, photoTextDraft = null,
            review = emptyList(), analysisStatus = null) }
    }

    private fun runAction(progress: String, block: suspend () -> Unit) {
        if (state.value.busy || operation?.isActive == true) return
        operation = viewModelScope.launch {
            _state.update { it.copy(progress = progress, errorMessage = null) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportError(e.message?.take(220) ?: "Не удалось выполнить действие")
            } finally {
                _state.update { it.copy(progress = null) }
            }
        }
    }

    fun cancelAction() { operation?.cancel() }
    fun importPhoto(uri: Uri) = runAction("Добавляю фото…") { setPhoto(files.importFromUri(uri).path) }

    private fun importShared(draft: ShareDraft) = runAction("Получаю данные…") {
        val text = draft.text.orEmpty().trim()
        if (text.isNotBlank()) {
            val first = text.lineSequence().first().trim().take(TaskTitleValidator.MAX_LENGTH)
            val isLink = first.startsWith("https://") || first.startsWith("http://")
            val title = if (isLink) "Открыть ссылку" else first
            val notes = if (isLink) text else text.removePrefix(first).trim()
            edit { it.copy(title = title, notes = notes) }
        }
        draft.imageUri?.let { setPhoto(files.importFromUri(Uri.parse(it)).path) }
        if (text.isNotBlank() && draft.imageUri == null) {
            val classes = StudySchedule.parse(text)
            if (classes.isNotEmpty()) presentSchedule(classes, "Расписание из сообщения")
        }
    }

    fun scanCode(taken: File? = null) = runAction("Сканирую код…") {
        val path = taken?.path ?: state.value.photoPath ?: error("Добавьте фото с кодом")
        try {
            val code = tools.readCode(path)
            suggest("Код добавлен в описание") { it.copy(notes = appendDistinct(it.notes, code)) }
        } finally {
            if (taken != null) files.delete(taken.path)
        }
    }

    private fun context() = ExtractionContext(categories = state.value.categories.map { it.name })

    private suspend fun layout(path: String): String {
        val current = state.value
        if (current.photoPath != path) throw CancellationException()
        if (current.recognizedText.isNotBlank()) return current.recognizedText
        val result = ocr.recognize(path)
        if (state.value.photoPath != path) throw CancellationException()
        _state.update { it.copy(recognizedText = result.text, photoReading = PhotoReading.from(result)) }
        return result.text
    }

    fun editPhotoText() = runAction("Читаю фото…") {
        val path = state.value.photoPath ?: return@runAction
        val text = layout(path)
        _state.update { it.copy(photoTextDraft = text) }
    }

    fun changePhotoText(text: String?) {
        _state.update { if (it.photoTextDraft == null) it else it.copy(photoTextDraft = text) }
    }

    fun applyPhotoText() {
        val current = state.value
        val draft = current.photoTextDraft ?: return
        if (current.busy || current.photoPath == null || draft.isBlank() || draft.length > PHOTO_TEXT_LIMIT) return
        edit { it.withPhotoText(draft) }
        analyzePhoto()
    }

    fun analyzePhoto() = runAction("Читаю фото…") {
        val path = state.value.photoPath ?: return@runAction
        val text = layout(path)
        _state.update { it.copy(progress = "Ищу события…") }
        val result = ai.analyze(text, context())
        if (state.value.photoPath != path) return@runAction
        val reading = state.value.photoReading
        val status = listOfNotNull(result.status, reading?.status).joinToString(" ")
        val classes = StudySchedule.parse(text)
        if (classes.size >= 2 && classes.size > result.events.size) {
            val hint = if (classes.size > 10) " С фото показаны первые 10 занятий. Для остальных импортируйте файл." else ""
            presentSchedule(classes.take(10), status + hint)
        } else {
            present(result.events, status, reviewAll = reading?.uncertainNumbers == true)
        }
    }

    fun sendToChatGpt(includePhoto: Boolean) = runAction("Готовлю запрос…") {
        val path = state.value.photoPath ?: error("Добавьте фото")
        val prompt = ai.manualPrompt(layout(path), context())
        channel.send(TaskEditorEvent.Share(tools.share(prompt, path.takeIf { includePhoto }, true), false))
    }

    fun pasteManual(json: String) = runAction("Проверяю ответ…") {
        val path = state.value.photoPath ?: error("Добавьте фото")
        require(json.length in 2..64_000) { "Проверьте размер ответа" }
        val parsed = ai.parseManual(json, layout(path), context())
        present(parsed, "ChatGPT · ручной импорт", reviewAll = true)
    }

    fun share(includePhoto: Boolean) = runAction("Готовлю напоминание…") {
        val current = state.value
        require(current.title.isNotBlank()) { "Введите название" }
        val message = buildString {
            appendLine(current.title.trim())
            current.dueDate?.let { date ->
                append("${formatDateWithYear(date)}, ${current.dueTime.format(CLOCK)}")
                current.endTime?.let { append("–${it.format(CLOCK)}") }
                appendLine()
            }
            if (current.notes.isNotBlank()) appendLine(current.notes.trim())
            current.checklist.filterNot { it.text.isBlank() }.forEach {
                appendLine((if (it.isDone) "✓ " else "• ") + it.text)
            }
        }.trim()
        channel.send(TaskEditorEvent.Share(tools.share(message, current.photoPath.takeIf { includePhoto }, false), true))
    }

    fun importSchedule(uri: Uri) = runAction("Читаю расписание…") {
        presentSchedule(importer.read(uri), "Импорт расписания", fromFile = true)
    }

    private suspend fun presentSchedule(entries: List<ImportedClass>, status: String, fromFile: Boolean = false) {
        val limit = StudySchedule.MAX_ENTRIES
        val hint = if (entries.size == limit) " Лимит — $limit занятий. Проверьте, все ли занятия попали в список." else ""
        present(entries.map { it.event }, status + hint, reviewAll = true,
            until = entries.associate { it.event to it.until }, fromFile = fromFile)
    }

    private suspend fun present(
        results: List<EventExtraction>,
        status: String,
        reviewAll: Boolean = false,
        until: Map<EventExtraction, LocalDate?> = emptyMap(),
        fromFile: Boolean = false,
    ) {
        require(results.isNotEmpty()) { "Не удалось найти события. Уточните дату или попробуйте другой снимок." }
        existing = tasks.observeTasks().first().map { it.task }
        val rows = results.reviewItems(existing).map { it.copy(until = until[it.event]) }
        _state.update { it.copy(analysisStatus = status, notice = null) }
        if (rows.size == 1 && !reviewAll && !state.value.hasContent && rows.first().duplicate == null) {
            suggest("Проверьте поля перед сохранением") { it.withEvent(rows.single()) }
        } else {
            _state.update { it.copy(review = rows, reviewFromFile = fromFile) }
        }
    }

    fun changeReview(index: Int, item: ReviewItem) {
        val match = item.event.matchingTask(existing)
        val updated = if (item.duplicate == match) item else item.copy(duplicate = match, merge = false, selected = match == null)
        _state.update { s ->
            s.copy(review = s.review.mapIndexed { i, old -> if (i == index) updated else old }, errorMessage = null)
        }
    }

    fun selectNewReminders(select: Boolean) {
        _state.update { if (it.busy) it else it.selectNewReminders(select) }
    }

    fun dismissReview() {
        if (!state.value.isSaving) _state.update { it.copy(review = emptyList(), errorMessage = null) }
    }

    fun useFirst() {
        val first = state.value.review.firstOrNull() ?: return
        suggest("Поля заполнены. Проверьте дату и время") { it.withEvent(first) }
    }

    fun saveSelected() {
        val current = state.value
        if (current.busy || !current.canSaveSelection) return
        persist {
            val base = TaskEditorUiState(
                isLoading = false, categories = current.categories, dueTime = current.dueTime,
                photoPath = current.photoPath.takeUnless { current.reviewFromFile },
                recognizedText = if (current.reviewFromFile) "" else current.recognizedText,
            )
            val writes = current.selected.map { item ->
                val target = item.duplicate.takeIf { item.merge }
                base.withEvent(item).asWrite(target, target != null)
            }
            edits.save(writes, copyPhotos = true)
            if (current.hasContent || (current.reviewFromFile && current.photoPath != null)) {
                _state.update { it.copy(review = emptyList(), isSaving = false, notice = "Исходная форма сохранена без изменений") }
            } else {
                if (current.photoPath != originalPhoto) files.delete(current.photoPath)
                channel.send(TaskEditorEvent.Close)
            }
        }
    }

    fun onVoicePermissionDenied() = reportError("Для голосового ввода разрешите доступ к микрофону")

    fun startVoiceInput() {
        if (voiceJob?.isActive == true || state.value.isSaving || state.value.progress != null) return
        if (!speech.hasPermission()) return onVoicePermissionDenied()
        val session = ++voiceSession
        _state.update {
            it.copy(showVoiceSheet = true, voicePhase = VoicePhase.LOADING, voiceText = "",
                voiceError = null, errorMessage = null)
        }
        voiceJob = viewModelScope.launch {
            try {
                val spoken = speech.recognize(
                    onReady = { if (session == voiceSession) _state.update { it.copy(voicePhase = VoicePhase.LISTENING) } },
                    onPartial = { partial ->
                        if (session == voiceSession && partial.isNotBlank()) _state.update { it.copy(voiceText = partial) }
                    },
                    onDecoding = {
                        if (session == voiceSession) _state.update { it.copy(voicePhase = VoicePhase.PROCESSING) }
                    },
                )
                if (session != voiceSession) return@launch
                val text = SpokenTextNormalizer.normalize(spoken).trim()
                require(text.isNotBlank()) { "Не удалось распознать речь. Попробуйте ещё раз." }
                _state.update { it.copy(voicePhase = VoicePhase.PROCESSING, voiceText = text) }
                val command = VoiceEditParser.parse(text)
                if (command != null && command.hasChanges && (state.value.hasContent || command.hasDescriptionChanges)) {
                    suggest("Команда применена к черновику") { it.withCommand(command) }
                } else {
                    val event = vlm.extractEvent(text, context())
                    if (session != voiceSession) return@launch
                    _state.update { it.copy(showVoiceSheet = false, voiceText = "", voicePhase = VoicePhase.IDLE) }
                    present(listOf(event), "Офлайн · GigaAM")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session == voiceSession) _state.update {
                    it.copy(voicePhase = VoicePhase.IDLE, voiceError = e.message ?: "Не удалось разобрать речь")
                }
            } finally {
                if (session == voiceSession) voiceJob = null
            }
        }
    }

    fun stopVoiceInput() {
        if (state.value.voicePhase == VoicePhase.LISTENING) speech.stop()
    }

    fun cancelVoiceInput() {
        voiceSession++
        voiceJob?.cancel()
        if (voiceJob != null) speech.cancel()
        voiceJob = null
        _state.update { it.copy(showVoiceSheet = false, voicePhase = VoicePhase.IDLE, voiceError = null, voiceText = "") }
    }

    fun save() {
        val current = state.value
        if (current.busy || (id != 0L && original == null)) return
        if (!TaskTitleValidator.isValid(current.title)) {
            _state.update { it.copy(titleError = "Введите название (до ${TaskTitleValidator.MAX_LENGTH} символов)") }
            return
        }
        if (current.reminderOffsets.size > ReminderOffsets.MAX_EXTRA_REMINDERS) {
            return reportError("Выберите не более трёх дополнительных напоминаний")
        }
        persist {
            edits.save(listOf(current.asWrite(original)))
            originalPhoto = current.photoPath
            originalVoice = current.voicePath
            channel.send(TaskEditorEvent.Close)
        }
    }

    fun delete() {
        if (id > 0) persist {
            tasks.deleteTask(id)
            _state.update { it.copy(isSaving = false) }
            channel.send(TaskEditorEvent.Close)
        }
    }

    private fun persist(block: suspend () -> Unit) {
        if (state.value.isSaving) return
        _state.update { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(isSaving = false, errorMessage = if (e is IllegalArgumentException || e is IllegalStateException)
                        e.message?.take(160) else "Не удалось сохранить задачу. Проверьте свободное место.")
                }
            }
        }
    }

    override fun onCleared() {
        if (voiceJob != null) cancelVoiceInput()
        operation?.cancel()
        val current = state.value
        if (!current.isSaving) {
            if (current.photoPath != originalPhoto) files.delete(current.photoPath)
            if (current.voicePath != originalVoice) files.deleteRecording(current.voicePath)
        }
        super.onCleared()
    }
}

/** The assistant and the microphone use the same local, reversible editing rules. */
internal fun TaskEditorUiState.withCommand(command: VoiceEditCommand, today: LocalDate = LocalDate.now()): TaskEditorUiState {
    val repeat = if (command.clearRecurrence) RecurrenceUnit.NONE else command.recurrence ?: recurrence
    var date = command.date ?: dueDate
    if (date == null && (command.time != null || repeat != RecurrenceUnit.NONE)) date = today
    if (date != null && repeat == RecurrenceUnit.WEEKDAYS) date = ReminderSchedule.firstWeekdayOnOrAfter(date)
    val offsets = if (command.clearOffsets) emptySet() else
        (reminderOffsets + listOfNotNull(command.addOffsetMinutes)) - listOfNotNull(command.removeOffsetMinutes).toSet()
    val newNotes = when {
        command.clearDescription -> ""
        command.description != null -> command.description
        command.appendDescription != null -> appendDistinct(notes, command.appendDescription)
        else -> notes
    }
    return copy(
        title = command.title?.take(TaskTitleValidator.MAX_LENGTH) ?: title, titleError = null,
        notes = newNotes, dueDate = date, dueTime = command.time ?: dueTime,
        recurrence = repeat, until = until.takeUnless { repeat == RecurrenceUnit.NONE }, reminderOffsets = offsets,
    )
}
