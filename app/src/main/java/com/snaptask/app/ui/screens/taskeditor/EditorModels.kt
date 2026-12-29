package com.snaptask.app.ui.screens.taskeditor

import com.snaptask.app.data.TaskWrite
import com.snaptask.app.data.local.CategoryEntity
import com.snaptask.app.data.local.ChecklistItemEntity
import com.snaptask.app.data.local.TaskEntity
import com.snaptask.app.domain.DateUtils
import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.ReminderOffsets
import com.snaptask.app.domain.TaskPriority
import com.snaptask.app.domain.TaskTitleValidator
import com.snaptask.app.ocr.OcrQuality
import com.snaptask.app.ocr.OcrResult
import com.snaptask.app.ocr.RussianOcr
import com.snaptask.app.study.StudySchedule
import com.snaptask.app.vlm.EventExtraction
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

const val EDITOR_ACTION_VOICE = "voice"
const val EDITOR_ACTION_PHOTO = "photo"
internal val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

data class ChecklistDraft(val text: String = "", val isDone: Boolean = false)

internal const val PHOTO_TEXT_LIMIT = 24_000

data class PhotoReading(val confidence: Int, val uncertainNumbers: Boolean) {
    val status: String get() = "Уверенность OCR $confidence %" +
        if (uncertainNumbers) ". Сверьте цифры на фото, особенно дату и время." else ""

    companion object {
        fun from(result: OcrResult) = PhotoReading(
            (result.confidence.coerceIn(0f, 1f) * 100).toInt(),
            result.lines.any { line ->
                line.text.any(Char::isDigit) && (
                    line.confidence < OcrQuality.FALLBACK_CONFIDENCE_TRIGGER ||
                        RussianOcr.malformedDate(line.text) ||
                        RussianOcr.repair(line.text).count(Char::isDigit) > line.text.count(Char::isDigit)
                    )
            },
        )
    }
}

enum class VoicePhase { IDLE, LOADING, LISTENING, PROCESSING }

data class ReviewItem(
    val event: EventExtraction,
    val selected: Boolean = true,
    val until: LocalDate? = null,
    val duplicate: TaskEntity? = null,
    val merge: Boolean = false,
) {
    val valid: Boolean get() = TaskTitleValidator.isValid(event.title) &&
        (event.time == null || event.date != null) &&
        (event.endTime == null || (event.time != null && event.time != event.endTime)) &&
        (until == null || (event.date != null && until >= event.date))
}

data class TaskEditorUiState(
    val isNew: Boolean = true,
    val isLoading: Boolean = true,
    val title: String = "",
    val notes: String = "",
    val categoryId: Long? = null,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val dueDate: LocalDate? = null,
    val dueTime: LocalTime = LocalTime.of(9, 0),
    val endTime: LocalTime? = null,
    val recurrence: RecurrenceUnit = RecurrenceUnit.NONE,
    val until: LocalDate? = null,
    val reminderOffsets: Set<Int> = emptySet(),
    val escalationMinutes: Int = 0,
    val checklist: List<ChecklistDraft> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val photoPath: String? = null,
    val voicePath: String? = null,
    val sharedAt: Long? = null,
    val recognizedText: String = "",
    val photoReading: PhotoReading? = null,
    val photoTextDraft: String? = null,
    val review: List<ReviewItem> = emptyList(),
    val reviewFromFile: Boolean = false,
    val analysisStatus: String? = null,
    val progress: String? = null,
    val showVoiceSheet: Boolean = false,
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val voiceText: String = "",
    val voiceError: String? = null,
    val autoStartAction: String? = null,
    val notice: String? = null,
    val canUndo: Boolean = false,
    val titleError: String? = null,
    val errorMessage: String? = null,
    val isSaving: Boolean = false,
) {
    val busy: Boolean get() = isSaving || isLoading || progress != null || showVoiceSheet
    val hasContent: Boolean get() = !isNew || title.isNotBlank() || notes.isNotBlank() ||
        dueDate != null || checklist.isNotEmpty() || voicePath != null
    val selected: List<ReviewItem> get() = review.filter { it.selected }
    fun selectNewReminders(select: Boolean): TaskEditorUiState = copy(
        review = review.map { it.copy(selected = select && it.duplicate == null, merge = false) },
        errorMessage = null,
    )
    val canSaveSelection: Boolean get() {
        val chosen = selected
        if (chosen.isEmpty() || chosen.any { !it.valid }) return false
        val slots = chosen.mapNotNull { item ->
            item.event.date?.let { it to (item.event.time ?: dueTime) }
        }
        return slots.distinct().size == slots.size
    }
}

internal fun TaskEditorUiState.withPhotoText(text: String): TaskEditorUiState {
    require(photoPath != null && text.isNotBlank() && text.length <= PHOTO_TEXT_LIMIT)
    return copy(
        recognizedText = text.trim(), photoTextDraft = null,
        photoReading = photoReading.takeIf { text.trim() == recognizedText.trim() },
        analysisStatus = null,
    )
}

internal fun TaskEditorUiState.withTask(
    task: TaskEntity,
    items: List<ChecklistItemEntity>,
    photo: String?,
): TaskEditorUiState {
    val due = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(DateUtils.zone) }
    return copy(
        isLoading = false, isNew = false, title = task.title, notes = task.notes,
        categoryId = task.categoryId, priority = TaskPriority.fromValue(task.priority),
        dueDate = due?.toLocalDate(), dueTime = due?.toLocalTime() ?: LocalTime.of(9, 0),
        endTime = task.durationMinutes?.let { due?.plusMinutes(it.toLong())?.toLocalTime() },
        recurrence = RecurrenceUnit.fromValue(task.recurrenceUnit),
        until = task.recurrenceUntil?.let(DateUtils::toLocalDate),
        reminderOffsets = ReminderOffsets.parse(task.reminderOffsets),
        escalationMinutes = task.escalationMinutes,
        checklist = items.map { ChecklistDraft(it.text, it.isDone) },
        photoPath = photo, voicePath = task.voicePath,
        recognizedText = task.recognizedText, sharedAt = task.sharedAt,
    )
}

internal fun TaskEditorUiState.asWrite(previous: TaskEntity?, merge: Boolean = false): TaskWrite {
    val date = dueDate
    val due = date?.atTime(dueTime)?.atZone(DateUtils.zone)?.toInstant()?.toEpochMilli()
    val duration = endTime?.takeIf { due != null }?.let {
        val minutes = Duration.between(dueTime, it).toMinutes().toInt()
        require(minutes != 0) { "Начало и конец совпадают" }
        if (minutes > 0) minutes else minutes + 1440
    }
    val repeat = if (due == null) RecurrenceUnit.NONE else recurrence
    val lastDay = until?.takeIf { repeat != RecurrenceUnit.NONE }
    require(date == null || lastDay == null || lastDay >= date) { "Повторение заканчивается раньше начала" }
    val yearAnchor = when {
        repeat != RecurrenceUnit.YEARLY || date == null -> 0
        previous?.yearAnchor == 229 && previous.dueAt?.let(DateUtils::toLocalDate) == date -> 229
        else -> date.monthValue * 100 + date.dayOfMonth
    }
    val task = (previous ?: TaskEntity(title = title)).copy(
        title = TaskTitleValidator.normalize(title), notes = notes.trim(),
        categoryId = categoryId, priority = priority.value, dueAt = due,
        durationMinutes = duration, recurrenceUnit = repeat.value,
        recurrenceUntil = lastDay?.let { DateUtils.startOfDay(it.plusDays(1)) - 1 },
        reminderOffsets = if (due != null) ReminderOffsets.format(reminderOffsets) else "",
        yearAnchor = yearAnchor, escalationMinutes = if (due == null) 0 else escalationMinutes,
        recognizedText = recognizedText, voicePath = voicePath, sharedAt = sharedAt,
    )
    val items = checklist.filter { it.text.isNotBlank() }
        .map { ChecklistItemEntity(taskId = task.id, text = it.text.trim(), isDone = it.isDone) }
    return TaskWrite(task, items, photoPath, previous, merge)
}

internal fun TaskEditorUiState.withEvent(item: ReviewItem): TaskEditorUiState {
    val event = item.event
    val interval = if (event.time != null && event.endTime != null) {
        "${event.time.format(CLOCK)}–${event.endTime.format(CLOCK)}"
    } else null
    val description = event.description.trim().takeIf {
        it.isNotBlank() && it != recognizedText.trim() && it != event.title.trim()
    }.orEmpty()
    val generated = when {
        interval == null || description.contains(interval) -> description
        else -> listOf(interval, description).filter(String::isNotBlank).joinToString(" · ")
    }
    val cleanNotes = if (recognizedText.isNotBlank() && notes.trim() == recognizedText.trim()) "" else notes
    val targetCategory = categories.firstOrNull { it.name.equals(event.category, ignoreCase = true) }
    val items = (checklist + event.checklist.map { ChecklistDraft(it) }).distinctBy { it.text.trim().lowercase() }
    val newDate = event.date ?: dueDate
    return copy(
        title = event.title.ifBlank { title }.take(TaskTitleValidator.MAX_LENGTH),
        titleError = null, notes = appendDistinct(cleanNotes, generated),
        categoryId = targetCategory?.id ?: categoryId, priority = event.priority ?: priority,
        dueDate = newDate, dueTime = event.time ?: dueTime,
        endTime = if (event.time != null) event.endTime else endTime,
        recurrence = event.recurrence.takeUnless { it == RecurrenceUnit.NONE } ?: recurrence,
        until = item.until ?: until, checklist = items, review = emptyList(),
        errorMessage = null,
    )
}

internal fun appendDistinct(original: String, extra: String): String = when {
    extra.isBlank() || original.contains(extra.trim(), ignoreCase = true) -> original
    original.isBlank() -> extra.trim()
    else -> original.trimEnd() + "\n" + extra.trim()
}

internal fun EventExtraction.matchingTask(existing: List<TaskEntity>): TaskEntity? {
    if (date == null || time == null) return null
    val due = date.atTime(time).atZone(DateUtils.zone).toInstant().toEpochMilli()
    return existing.firstOrNull { !it.isCompleted && it.deletedAt == null &&
        it.dueAt?.div(60_000L) == due / 60_000L && it.title.trim().equals(title.trim(), ignoreCase = true)
    }
}

internal fun List<EventExtraction>.reviewItems(existing: List<TaskEntity>): List<ReviewItem> =
    sortedWith(compareBy({ it.date ?: LocalDate.MAX }, { it.time ?: LocalTime.MAX }))
        .distinctBy { event ->
            Triple(event.date, event.time, TaskTitleValidator.normalize(event.title).lowercase().replace('ё', 'е'))
        }
        .take(StudySchedule.MAX_ENTRIES)
        .map { event ->
            val duplicate = event.matchingTask(existing)
            ReviewItem(event, selected = duplicate == null, duplicate = duplicate)
        }
