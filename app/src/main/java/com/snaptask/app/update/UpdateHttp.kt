package com.snaptask.app.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val RESERVE = 96L * 1024 * 1024
private const val PART_LIFETIME = 7L * 24 * 3600 * 1000

/** GitHub may redirect both the index and a ranged request. Validate every hop before connecting. */
private fun get(url: String, offset: Long): HttpsURLConnection {
    var uri = URI(url)
    repeat(5) { hop ->
        if (!allowedReleaseUrl(uri, redirect = hop > 0)) throw UpdateFailure("Недопустимый адрес загрузки.")
        val request = (uri.toURL().openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 12_000
            useCaches = false
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "SnapTask-Android")
            if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
        }
        try {
            when (request.responseCode) {
                301, 302, 303, 307, 308 -> uri = uri.resolve(
                    request.getHeaderField("Location") ?: throw UpdateFailure("Нет адреса перенаправления."),
                )
                200, 206 -> {
                    if (request.contentEncoding?.equals("identity", true) == false) {
                        throw UpdateFailure("Сервер изменил формат файла.")
                    }
                    return request
                }
                404 -> throw UpdateFailure("Файл обновления пока не опубликован (404).")
                else -> throw UpdateFailure("Сервер обновлений вернул ошибку ${request.responseCode}.")
            }
        } catch (e: Exception) {
            request.disconnect()
            throw e
        }
        request.disconnect()
    }
    throw UpdateFailure("Слишком много перенаправлений.")
}

internal suspend fun fetchIndex(): ByteArray {
    val context = currentCoroutineContext()
    val request = get(INDEX_URL, 0)
    try {
        if (request.responseCode != 200 || request.contentLengthLong > MAX_INDEX_BYTES) {
            throw UpdateFailure("Некорректный размер update.json.")
        }
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        request.inputStream.use { input ->
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_INDEX_BYTES) throw UpdateFailure("Файл update.json слишком велик.")
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    } finally {
        request.disconnect()
    }
}

/** A 200 after Range means the server ignored it. Start over instead of appending the full file. */
internal fun resumeOffset(
    status: Int,
    range: String?,
    length: Long,
    saved: Long,
    size: Long,
): Long {
    val offset = when {
        status == 200 && range == null -> 0L
        status == 206 && saved in 1 until size && range == "bytes $saved-${size - 1}/$size" -> saved
        else -> throw UpdateFailure("Сервер прислал неверный диапазон файла.")
    }
    if (length != -1L && length != size - offset) throw UpdateFailure("Размер файла на сервере изменился.")
    return offset
}

internal fun requireStorage(directory: File, bytes: Long) {
    if (directory.usableSpace < bytes + RESERVE) {
        throw UpdateFailure("Недостаточно места. Освободите ещё место и повторите загрузку.")
    }
}

internal class Downloads(private val context: Context) {
    private val directory get() = File(context.noBackupFilesDir, "update-downloads").apply { mkdirs() }
    fun file(asset: Artifact) = File(directory, asset.fileName)

    fun cleanup(release: Release?) {
        val current = release?.let { listOf(it.apk.fileName) + it.packs.map { pack -> pack.archive.fileName } }
        val stale = System.currentTimeMillis() - PART_LIFETIME
        directory.listFiles()?.forEach {
            if (it.lastModified() < stale || (current != null && it.name !in current)) it.delete()
        }
    }

    private fun network(wifiOnly: Boolean) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val caps = manager.getNetworkCapabilities(manager.activeNetwork)
        if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
            throw UpdateFailure("Нет интернета. Продолжите загрузку после подключения.")
        }
        if (wifiOnly && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            throw UpdateFailure("Подключитесь к Wi-Fi или разрешите загрузку по мобильной сети.")
        }
    }

    suspend fun obtain(
        asset: Artifact,
        extraBytes: Long,
        wifiOnly: Boolean,
        progress: (Long) -> Unit,
        verifying: () -> Unit,
    ): File {
        val job = currentCoroutineContext()
        val target = file(asset)
        if (target.length() > asset.size) target.delete()
        val saved = target.length()
        requireStorage(directory, asset.size - saved + extraBytes)
        if (saved != asset.size) {
            network(wifiOnly)
            progress(saved)
            val response = get(asset.url, saved)
            try {
                var written = resumeOffset(
                    response.responseCode, response.getHeaderField("Content-Range"),
                    response.contentLengthLong, saved, asset.size,
                )
                response.inputStream.use { input ->
                    FileOutputStream(target, written > 0).use { output ->
                        if (written == 0L && saved > 0) requireStorage(directory, asset.size + extraBytes)
                        val buffer = ByteArray(128 * 1024)
                        var nextProgress = 0L
                        var nextNetworkCheck = 0L
                        while (true) {
                            job.ensureActive()
                            val now = System.nanoTime()
                            if (now >= nextNetworkCheck) {
                                network(wifiOnly)
                                nextNetworkCheck = now + 1_000_000_000L
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (written + count > asset.size) {
                                target.delete()
                                throw UpdateFailure("Загрузка превысила подписанный размер.")
                            }
                            output.write(buffer, 0, count)
                            written += count
                            if (now >= nextProgress || written == asset.size) {
                                progress(written)
                                nextProgress = now + 150_000_000L
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (written != asset.size) throw UpdateFailure("Загрузка прервалась. Можно продолжить.")
            } finally {
                response.disconnect()
            }
        }
        job.ensureActive()
        verifying()
        if (!target.matchesArtifact(asset) { job.ensureActive() }) {
            target.delete()
            throw UpdateFailure("SHA-256 не совпадает. Повреждённый файл удалён.")
        }
        return target
    }
}
