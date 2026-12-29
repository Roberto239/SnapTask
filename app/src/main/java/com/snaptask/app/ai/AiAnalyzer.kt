package com.snaptask.app.ai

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
        val engine = if (events.any { it.usedModel }) "Qwen3" else "разбор по правилам"
        return AnalysisResult(sortedEvents(events), "Офлайн · $engine. Проверьте события перед сохранением.")
    }
}
