package com.snaptask.app.ai

import com.snaptask.app.vlm.EventExtraction

/**
 * Подписанный конфиг каталога. Поле `aiConfig` сохраняется в манифесте обновлений
 * для совместимости с уже установленной 1.5.0; само приложение работает офлайн.
 */
internal data class AiConfig(
    val promptVersion: Int = 1,
    val models: List<String> = listOf(
        "google/gemma-4-31b-it:free",
        "google/gemma-4-26b-a4b-it:free",
        "nvidia/nemotron-3.5-super-vl:free",
        "particle-ai/particle-1:free",
        "openrouter/free",
    ),
) {
    init {
        require(promptVersion in 1..1_000_000)
        require(models.size in 1..12 && models.distinct().size == models.size)
        require(models.all(::isFreeModel))
    }
}

private val freeId = Regex("""[a-z0-9][a-z0-9_-]{0,40}/[a-z0-9][a-z0-9._-]{0,90}:free""")

internal fun isFreeModel(id: String) = id == "openrouter/free" || freeId.matches(id)

data class AnalysisResult(val events: List<EventExtraction>, val status: String)
