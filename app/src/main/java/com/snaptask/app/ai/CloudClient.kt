package com.snaptask.app.ai

import com.snaptask.app.vlm.EventExtraction
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val ROUTER_CATALOG = "https://openrouter.ai/api/v1/models"
private const val ROUTER_CHAT = "https://openrouter.ai/api/v1/chat/completions"
// Google lists Gemma 4 as free-only in the Gemini API. No billable Gemini models or tools.
private const val GEMINI_CHAT =
    "https://generativelanguage.googleapis.com/v1beta/models/gemma-4-31b-it:generateContent"
private const val TIMEOUT_MESSAGE = "Сервис не ответил вовремя."

@Singleton
internal class CloudClient @Inject constructor(private val preferences: AiPreferences) {
    private val io = Dispatchers.IO.asExecutor()
    private var catalog: List<RouterModel> = emptyList()
    private var refreshedAt = 0L

    suspend fun analyze(
        options: AiOptions,
        config: AiConfig,
        prompt: String,
        image: String?,
        parse: (String) -> List<EventExtraction>,
    ): AnalysisResult = withTimeoutOrNull(15_000L) {
        val primary = if (Provider.OPEN_ROUTER in options.providers) Provider.OPEN_ROUTER else Provider.GEMINI
        val second = if (Provider.GEMINI in options.providers) Provider.GEMINI else primary
        var firstFailure: AiFailure? = null
        for ((attempt, provider) in listOf(primary, second).withIndex()) {
            try {
                preferences.checkLimit(provider)
                val instructions = if (attempt == 0) prompt else
                    "Проверь каждую дату и время по OCR. Верни строго JSON, без пояснений.\n$prompt"
                val answer = when (provider) {
                    Provider.OPEN_ROUTER -> {
                        val available = availableModels(options, config, image != null)
                        val id = available.getOrNull(attempt) ?: available.firstOrNull()
                            ?: throw AiFailure("Нет подходящей бесплатной модели OpenRouter.")
                        val response = request(options, provider, routerBody(id, instructions, image))
                        routerText(response)
                    }
                    Provider.GEMINI -> geminiText(request(options, provider, geminiBody(instructions, image)))
                }
                val events = try {
                    parse(answer)
                } catch (_: IllegalArgumentException) {
                    throw AiFailure(REVIEW_MESSAGE, retryable = true)
                }
                val source = if (image == null) "только текст" else "снимок и текст"
                val warning = firstFailure?.reason?.plus(" ").orEmpty()
                return@withTimeoutOrNull AnalysisResult(
                    events,
                    "$warning${provider.label} · $source. Проверьте события перед сохранением.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = when (e) {
                    is AiFailure -> e
                    is SocketTimeoutException -> AiFailure(TIMEOUT_MESSAGE, retryable = true)
                    is IOException -> AiFailure("Ошибка сети. Проверьте подключение.", retryable = true)
                    else -> AiFailure("Некорректный ответ ${provider.label}.", retryable = true)
                }
                if (attempt != 0) {
                    val messages = listOfNotNull(firstFailure?.reason, failure.reason).distinct()
                    throw AiFailure(messages.joinToString(" "))
                }
                if (failure.reason == LIMIT_MESSAGE || (primary == second && !failure.retryable)) throw failure
                firstFailure = failure
            }
        }
        throw AiFailure("Нет доступной модели.")
    } ?: throw AiFailure(TIMEOUT_MESSAGE)

    private suspend fun availableModels(options: AiOptions, config: AiConfig, image: Boolean): List<String> {
        val now = System.currentTimeMillis()
        if (catalog.isEmpty() || now - refreshedAt !in 0L..3_600_000L) {
            val data = request(options, Provider.OPEN_ROUTER, null).getJSONArray("data")
            catalog = (0 until data.length()).mapNotNull { index ->
                val model = data.optJSONObject(index) ?: return@mapNotNull null
                val id = model.optString("id")
                if (!isFreeModel(id)) return@mapNotNull null
                val architecture = model.optJSONObject("architecture") ?: return@mapNotNull null
                val pricing = model.optJSONObject("pricing") ?: return@mapNotNull null
                RouterModel(
                    id,
                    architecture.optJSONArray("input_modalities").strings(),
                    architecture.optJSONArray("output_modalities").strings(),
                    model.optJSONArray("supported_parameters").strings(),
                    pricing.keys().asSequence().associateWith { pricing.optString(it) },
                )
            }
            refreshedAt = now
        }
        return config.models.filter { id -> catalog.any { it.id == id && it.supports(image) } }
    }

    private fun JSONArray?.strings(): Set<String> =
        if (this == null) emptySet() else (0 until length()).map { optString(it) }.toSet()

    /** A socket read timeout alone cannot bound DNS, uploads or responses trickling in byte by byte.
     * The analysis deadline cancels this continuation and disconnects the transport, including writes. */
    private suspend fun request(options: AiOptions, provider: Provider, body: JSONObject?): JSONObject {
        val url = when {
            body == null -> ROUTER_CATALOG
            provider == Provider.OPEN_ROUTER -> ROUTER_CHAT
            else -> GEMINI_CHAT
        }
        val payload = body?.toString()?.toByteArray()
        val limit = if (body == null) 4 * 1024 * 1024 else 256 * 1024
        val bytes = suspendCancellableCoroutine<ByteArray> { continuation ->
            val connection = URL(url).openConnection() as HttpsURLConnection
            continuation.invokeOnCancellation { io.execute { connection.disconnect() } }
            io.execute {
                val result = runCatching {
                    try {
                        connection.apply {
                            instanceFollowRedirects = false
                            useCaches = false
                            connectTimeout = 4000
                            readTimeout = if (body == null) 4000 else 10_000
                            setRequestProperty("Accept", "application/json")
                            setRequestProperty("Cache-Control", "no-store")
                            if (payload != null) {
                                requestMethod = "POST"
                                doOutput = true
                                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                                setFixedLengthStreamingMode(payload.size)
                            }
                        }
                        if (!continuation.isActive) throw CancellationException()
                        preferences.authorize(options, provider, connection, payload != null)
                        if (!continuation.isActive) throw CancellationException()
                        if (payload != null) connection.outputStream.use { stream ->
                            var offset = 0
                            while (offset < payload.size) {
                                if (!continuation.isActive) throw CancellationException()
                                preferences.checkAccess(options)
                                val count = minOf(32_768, payload.size - offset)
                                stream.write(payload, offset, count)
                                offset += count
                            }
                        }
                        when (val code = connection.responseCode) {
                            200 -> Unit
                            429 -> throw preferences.throttled(provider, connection.getHeaderField("Retry-After"))
                            401, 403 -> throw AiFailure("${provider.label}: проверьте ключ и разрешения ($code).")
                            402 -> throw AiFailure("Бесплатный доступ ${provider.label} недоступен.")
                            else -> throw AiFailure(
                                "${provider.label}: ошибка $code.",
                                retryable = code in 500..599 || code in listOf(400, 404, 408, 422),
                            )
                        }
                        connection.inputStream.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(16_384)
                            while (true) {
                                if (!continuation.isActive) throw CancellationException()
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > limit) throw AiFailure("Ответ сервиса слишком велик.")
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                    } finally {
                        preferences.finished(connection)
                        connection.disconnect()
                    }
                }
                continuation.resumeWith(result)
            }
        }
        return JSONObject(bytes.toString(Charsets.UTF_8))
    }
}

internal fun routerBody(model: String, prompt: String, image: String?): JSONObject {
    require(isFreeModel(model))
    val parts = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
    if (image != null) {
        val url = JSONObject().put("url", "data:image/jpeg;base64,$image")
        parts.put(JSONObject().put("type", "image_url").put("image_url", url))
    }
    val price = JSONObject().put("prompt", 0).put("completion", 0).put("request", 0).put("image", 0)
    return JSONObject()
        .put("model", model)
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", parts)))
        .put("provider", JSONObject().put("max_price", price).put("require_parameters", true)
            .put("allow_fallbacks", false))
        .put("max_tokens", 3200)
        .put("temperature", 0)
        .put("response_format", JSONObject().put("type", "json_object"))
}

internal fun geminiBody(prompt: String, image: String?): JSONObject {
    val parts = JSONArray().put(JSONObject().put("text", prompt))
    if (image != null) {
        val bytes = JSONObject().put("mimeType", "image/jpeg").put("data", image)
        parts.put(JSONObject().put("inlineData", bytes))
    }
    return JSONObject()
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        .put("generationConfig", JSONObject().put("temperature", 0).put("maxOutputTokens", 3200))
}

private fun routerText(json: JSONObject): String {
    val choice = json.getJSONArray("choices").getJSONObject(0)
    require(choice.optString("finish_reason") == "stop")
    return choice.getJSONObject("message").get("content") as String
}

private fun geminiText(json: JSONObject): String {
    val candidate = json.getJSONArray("candidates").getJSONObject(0)
    require(candidate.getString("finishReason") == "STOP")
    val parts = candidate.getJSONObject("content").getJSONArray("parts")
    return (0 until parts.length()).map { parts.getJSONObject(it) }
        .filterNot { it.optBoolean("thought") }.joinToString("") { it.get("text") as String }
}
