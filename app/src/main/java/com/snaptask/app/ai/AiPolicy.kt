package com.snaptask.app.ai

import com.snaptask.app.vlm.EventExtraction
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException

data class AnalysisResult(val events: List<EventExtraction>, val status: String, val offline: Boolean = false)

internal enum class AiMode(val label: String) {
    AUTO("Авто"),
    ONLINE("Только онлайн"),
    OFFLINE("Только офлайн"),
}

internal enum class Provider(val label: String) {
    OPEN_ROUTER("OpenRouter"),
    GEMINI("Gemini API"),
}

internal data class AiOptions(
    val mode: AiMode = AiMode.AUTO,
    val consent: Boolean = false,
    val textOnly: Boolean = false,
    val providers: Set<Provider> = emptySet(),
    val generation: Long = 0,
)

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

internal data class RouterModel(
    val id: String,
    val inputs: Set<String>,
    val outputs: Set<String>,
    val parameters: Set<String>,
    val pricing: Map<String, String>,
) {
    fun supports(image: Boolean): Boolean =
        isFreeModel(id) && "text" in inputs && "text" in outputs && (!image || "image" in inputs) &&
            "response_format" in parameters && pricing.keys.containsAll(listOf("prompt", "completion")) &&
            pricing.values.all { it.toBigDecimalOrNull()?.signum() == 0 }
}

internal const val DAILY_LIMIT = 15
internal const val LIMIT_MESSAGE = "Достигнут лимит: 15 онлайн-запросов в день."

/** Reserve before sending, including a failed attempt or retry. A clock rollback cannot reset the counter. */
internal data class DailyUsage(val day: Long, val count: Int) {
    fun used(today: Long) = if (today > day) 0 else count

    fun reserve(today: Long): DailyUsage {
        val used = used(today)
        if (used !in 0 until DAILY_LIMIT) throw AiFailure(LIMIT_MESSAGE)
        return DailyUsage(maxOf(today, day), used + 1)
    }
}

internal fun retryAfterSeconds(header: String?, nowMillis: Long): Long {
    val value = header?.trim() ?: return 60
    val seconds = value.toLongOrNull()?.takeIf { it >= 0 } ?: runCatching {
        val until = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        (until.toEpochMilli() - nowMillis + 999) / 1000
    }.getOrNull() ?: return 60
    return seconds.coerceIn(1, 7 * 24 * 3600L)
}

/** A safe UI message. Never forward provider response bodies, prompts, URLs or exception messages. */
internal class AiFailure(
    val reason: String,
    val retryable: Boolean = false,
) : Exception(reason)

internal suspend fun routeAnalysis(
    options: AiOptions,
    online: suspend () -> AnalysisResult,
    offline: suspend () -> List<EventExtraction>,
): AnalysisResult {
    val reason = when {
        options.mode == AiMode.OFFLINE -> ""
        !options.consent -> "Нет согласия на отправку данных."
        options.providers.isEmpty() -> "Добавьте ключ в настройках анализа."
        else -> try {
            return online()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiFailure) {
            e.reason
        } catch (_: Exception) {
            "Онлайн-анализ недоступен. Проверьте сеть и ключ."
        }
    }
    if (options.mode == AiMode.ONLINE) return AnalysisResult(emptyList(), reason)
    val status = when {
        options.mode == AiMode.AUTO && options.consent -> "$reason Анализ на устройстве."
        else -> "Анализ на устройстве."
    }
    return try {
        AnalysisResult(offline(), status, offline = true)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        AnalysisResult(emptyList(), "$status Не удалось разобрать текст. Проверьте снимок.", offline = true)
    }
}
