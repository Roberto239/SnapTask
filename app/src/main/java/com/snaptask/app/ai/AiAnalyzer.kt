package com.snaptask.app.ai

import com.snaptask.app.vlm.EventExtraction
import com.snaptask.app.vlm.ExtractionContext
import com.snaptask.app.vlm.VlmEngine
import javax.inject.Inject
import javax.inject.Singleton

/** Полностью офлайн-разбор: OCR на телефоне, затем Qwen3 и проверка полей по тексту. */
@Singleton
class AiAnalyzer @Inject internal constructor(
    private val local: VlmEngine,
) {
    suspend fun analyze(ocrText: String, context: ExtractionContext): AnalysisResult {
        val events = local.describeEvents(ocrText, context)
        return AnalysisResult(sortedEvents(events), "Офлайн · Qwen3. Проверьте события перед сохранением.")
    }

    /** Ручной мост ChatGPT: формирует запрос и разбирает вставленный ответ без API-ключей. */
    fun manualPrompt(ocrText: String, context: ExtractionContext): String =
        EventJson.prompt(ocrText, context)

    fun parseManual(json: String, ocrText: String, context: ExtractionContext): List<EventExtraction> =
        EventJson.parse(json, ocrText, context)
}
