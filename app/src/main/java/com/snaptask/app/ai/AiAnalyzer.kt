package com.snaptask.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.snaptask.app.data.PhotoStorage
import com.snaptask.app.update.UpdateCatalog
import com.snaptask.app.vlm.EventExtraction
import com.snaptask.app.vlm.ExtractionContext
import com.snaptask.app.vlm.VlmEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.ZoneId
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class AiAnalyzer @Inject internal constructor(
    @ApplicationContext private val app: Context,
    private val preferences: AiPreferences,
    private val photos: PhotoStorage,
    private val cloud: CloudClient,
    private val catalog: UpdateCatalog,
    private val local: VlmEngine,
) {
    private val requests = Mutex()

    suspend fun analyze(
        imagePath: String,
        ocrText: String,
        context: ExtractionContext,
    ): AnalysisResult = withContext(Dispatchers.IO) {
        val options = preferences.settings().options
        routeAnalysis(
            options,
            online = { requests.withLock { online(options, imagePath, ocrText, context) } },
            offline = { sortedEvents(local.extractEvents(ocrText, context)) },
        )
    }

    fun manualPrompt(ocrText: String, context: ExtractionContext): String =
        EventJson.prompt(ocrText, context)

    /** Throws IllegalArgumentException with a safe Russian message on invalid/unconfirmed input. */
    fun parseManual(json: String, ocrText: String, context: ExtractionContext): List<EventExtraction> =
        EventJson.parse(json, ocrText, context)

    private suspend fun online(
        options: AiOptions,
        path: String,
        ocr: String,
        context: ExtractionContext,
    ): AnalysisResult {
        preferences.checkAccess(options)
        if (options.textOnly && ocr.isBlank()) throw AiFailure("На снимке не удалось распознать текст.")
        val file = File(path).canonicalFile.takeIf { photos.isOwnedPhoto(it) && it.isFile }
        if (!options.textOnly && file == null) throw AiFailure("Снимок недоступен.")
        // Reading the last signed configuration never triggers a network update check.
        val config = catalog.aiConfig()
        val prompt = EventJson.prompt(ocr, context, config.promptVersion)
        val hash = cacheKey(file, options, config, prompt, context)
        preferences.cached(options, hash)?.let {
            return it.copy(status = "Из памяти устройства. Проверьте события перед сохранением.")
        }
        val network = app.getSystemService(ConnectivityManager::class.java)
        val capabilities = network.getNetworkCapabilities(network.activeNetwork)
        if (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
            throw AiFailure("Нет подключения к интернету.")
        }
        val image = if (options.textOnly) null else try {
            Base64.getEncoder().encodeToString(privateJpeg(checkNotNull(file)))
        } catch (_: Exception) {
            throw AiFailure("Не удалось подготовить снимок.")
        }
        val result = cloud.analyze(options, config, prompt, image) { reply ->
            EventJson.parse(reply, ocr, context)
        }
        // An empty but valid answer must not mask events the offline parser can still find in AUTO.
        if (result.events.isEmpty()) throw AiFailure("Сервис не нашёл события.")
        preferences.remember(options, hash, result)
        return result
    }
}

internal fun cacheKey(
    file: File?,
    options: AiOptions,
    config: AiConfig,
    prompt: String,
    context: ExtractionContext,
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file?.inputStream()?.use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    val photoHash = digest.digest()
    digest.update(photoHash)
    val parts = listOf(options.toString(), config.toString(), prompt, context.today.toString(), ZoneId.systemDefault().id)
    for (field in parts + context.categories) {
        digest.update("${field.length}:".toByteArray())
        digest.update(field.toByteArray())
    }
    return Base64.getEncoder().encodeToString(digest.digest())
}

/** ImageDecoder applies EXIF orientation. Only flattened pixels enter the new JPEG. */
internal fun privateJpeg(file: File): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = 1600.0 / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize(
            (info.size.width * scale).roundToInt().coerceAtLeast(1),
            (info.size.height * scale).roundToInt().coerceAtLeast(1),
        )
    }
    return try {
        check(maxOf(bitmap.width, bitmap.height) <= 1600)
        val bytes = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes))
        bytes.toByteArray()
    } finally {
        bitmap.recycle()
    }
}
