package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import java.time.LocalDate
import java.time.LocalTime

data class EventExtraction(
    val title: String,
    val description: String,
    val date: LocalDate?,
    val time: LocalTime?,
    val category: String? = null,
    val priority: TaskPriority? = null,
    val recurrence: RecurrenceUnit = RecurrenceUnit.NONE,
    val checklist: List<String> = emptyList(),
    val rawText: String,
    val durationMs: Long,
    val generatedTokens: Int,
    val usedModel: Boolean = false,
    val endTime: LocalTime? = null,
)

/** Контекст, который помогает извлечь поля: категории пользователя и сегодняшняя дата. */
data class ExtractionContext(
    val categories: List<String> = emptyList(),
    val today: LocalDate = LocalDate.now(),
)

interface VlmEngine {
    /**
     * Извлекает событие из текста (OCR с фото или расшифровки голоса) офлайн-моделью.
     * Простые заметки разбираются эвристикой, сложные — Qwen3-0.6B.
     */
    suspend fun extractEvent(
        ocrText: String,
        context: ExtractionContext = ExtractionContext(),
    ): EventExtraction

    /** События с одного снимка в хронологическом порядке. */
    suspend fun extractEvents(
        ocrText: String,
        context: ExtractionContext = ExtractionContext(),
    ): List<EventExtraction> = listOf(extractEvent(ocrText, context))

    /** Для снимка принудительно запускаем модель: она заполняет и название, и описание/детали. */
    suspend fun describeEvents(
        ocrText: String,
        context: ExtractionContext = ExtractionContext(),
    ): List<EventExtraction> = extractEvents(ocrText, context)
}
