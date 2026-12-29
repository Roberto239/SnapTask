package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.ocr.OcrLayout
import java.time.LocalDate
import java.time.LocalTime

/**
 * Номера записей связывают ответ Qwen с исходными строками. Модель предлагает текстовые поля;
 * интервалы, категория, приоритет, повтор и пункты списка извлекаются из фактов документа.
 */
internal class EventPlan private constructor(
    val source: String,
    private val candidates: List<Candidate>,
    val needsModel: Boolean,
) {
    private data class Candidate(val base: EventExtraction, val evidence: String)

    val size get() = candidates.size

    fun promptText(): String = candidates.mapIndexed { index, candidate ->
        val compact = OcrTextCompactor.compact(candidate.evidence)
        "${index + 1}. ${compact.ifBlank { candidate.evidence }.replace('\n', ' ')}"
    }.joinToString("\n").take(1200)

    fun complete(modelText: String = "", generatedTokens: Int = 0): List<EventExtraction> {
        val responses = modelText.lineSequence().take(10).mapNotNull { line ->
            val fields = line.split('|')
            val number = fields.firstOrNull()?.trim()?.toIntOrNull() ?: return@mapNotNull null
            if (number !in 1..size || fields.size != 3) return@mapNotNull null
            number to (fields[1].trim() to fields[2].trim())
        }.toMap()
        val events = candidates.mapIndexed { index, (base, evidence) ->
            val (suggestion, details) = responses[index + 1] ?: ("" to "")
            val title = EventValidation.semanticTitle(suggestion, evidence)
            val proposed = base.copy(
                title = title ?: base.title,
                description = details.takeIf { it.isNotBlank() && it != "-" } ?: base.description,
                rawText = modelText, usedModel = modelText.isNotEmpty(), generatedTokens = generatedTokens,
            )
            val checked = EventValidation.sanitize(proposed, source)
            if (checked.description.isBlank() && base.description.isNotBlank() && details.isNotBlank()) {
                checked.copy(description = EventValidation.sanitize(base, source).description)
            } else checked
        }
        return events.distinctBy { it.date to it.time }
            .sortedWith(compareBy({ it.date ?: LocalDate.MAX }, { it.time ?: LocalTime.MAX }))
            .distinctBy {
                // Только явно заданный повтор. Совпадения двух дат по дню недели недостаточно.
                if (it.recurrence == RecurrenceUnit.NONE) it.date to it.time
                else it.title.lowercase() to it.time
            }
            .take(10)
    }

    companion object {
        fun from(text: String, context: ExtractionContext): EventPlan {
            val source = PrintedSchedule.normalize(OcrLayout.clean(text.take(24_000)))
            if (source.isBlank()) return EventPlan(source, emptyList(), false)
            val rows = EventSchedule.rows(source, context.today)
                .distinctBy { it.date to it.start }
                .sortedWith(compareBy({ it.date ?: LocalDate.MAX }, { it.start }))
                .take(10)
            if (rows.isNotEmpty()) {
                val candidates = rows.map { row ->
                    val title = row.title ?: EventValidation.sourceTitle(row.evidence) ?: "Событие с фотографии"
                    val recurrence = EventHeuristics.detectRecurrence(row.evidence)
                    val event = EventExtraction(
                        title = title,
                        description = row.summary(row.end),
                        date = row.date ?: EventHeuristics.recurrenceAnchorDate(recurrence, row.evidence, context.today),
                        time = row.start, endTime = row.end,
                        category = EventCategories.resolve("", "$title\n${row.evidence}", context.categories),
                        priority = EventHeuristics.detectPriority(row.evidence),
                        recurrence = recurrence,
                        checklist = if (rows.size == 1) ChecklistExtractor.extractTextList(source).items else emptyList(),
                        rawText = "", durationMs = 0, generatedTokens = 0,
                    )
                    Candidate(event, row.evidence)
                }
                return EventPlan(source, candidates, rows.any { it.title == null })
            }
            val parsed = EventParser.parse("", source, context.today, context.categories)
            val conflicting = EventSchedule.ambiguous(source)
            val multipleTimes = EventSchedule.times(source).size > 1
            val event = EventExtraction(
                title = parsed.title, description = parsed.description,
                date = parsed.date.takeUnless { conflicting && EventSchedule.dates(source, context.today).size > 1 },
                time = parsed.time.takeUnless { conflicting || multipleTimes },
                category = parsed.category, priority = parsed.priority, recurrence = parsed.recurrence,
                checklist = parsed.checklist, rawText = "", durationMs = 0, generatedTokens = 0,
            )
            val needsModel = EventParser.shouldUseQwen(source) && parsed.checklist.isEmpty() &&
                (source.length > 90 || EventValidation.semanticTitle(event.title, source) == null)
            return EventPlan(source, listOf(Candidate(event, source)), needsModel)
        }
    }
}
