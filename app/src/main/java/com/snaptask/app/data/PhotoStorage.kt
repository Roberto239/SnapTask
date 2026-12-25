package com.snaptask.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Фотографии задач хранятся только во внутреннем хранилище приложения.
 * В базу попадает абсолютный путь к файлу.
 */
@Singleton
class PhotoStorage @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val photosDir: File
        get() = File(context.filesDir, DIRECTORY).apply { mkdirs() }

    fun newPhotoFile(): File =
        File(photosDir, "photo_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg")

    suspend fun importFromUri(uri: Uri): File = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Выберите фотографию через системное меню" }
        val target = newPhotoFile()
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Не удалось открыть изображение")
            input.use { source ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_IMPORT_BYTES) error("Файл больше 30 МБ")
                        output.write(buffer, 0, read)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не удалось прочитать изображение" }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        target
    }

    fun delete(path: String?) {
        if (path.isNullOrBlank()) return
        val file = File(path)
        if (file.parentFile?.canonicalFile == photosDir.canonicalFile) {
            file.delete()
        }
    }

    /** Лежит ли файл в хранилище фотографий приложения. */
    fun isOwnedPhoto(file: File): Boolean =
        runCatching { file.canonicalFile.parentFile == photosDir.canonicalFile }
            .getOrDefault(false)

    fun ownsRecording(file: File): Boolean =
        runCatching { file.canonicalFile.parentFile == File(context.filesDir, "voice-notes").canonicalFile }
            .getOrDefault(false)

    fun deleteRecording(path: String?) {
        path?.let(::File)?.takeIf(::ownsRecording)?.delete()
    }

    fun importRecording(source: File): File {
        val dir = File(context.filesDir, "voice-notes").apply { mkdirs() }
        val target = File(dir, "${UUID.randomUUID()}.m4a")
        try {
            return source.copyTo(target)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    /** Копирует фото из распакованной резервной копии в хранилище приложения. */
    fun importBackupPhoto(source: File): File {
        val target = newPhotoFile()
        try {
            source.inputStream().use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, DEFAULT_BUFFER_SIZE)
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return target
    }

    /**
     * Удаляет файлы, которые не привязаны ни к одной задаче.
     * Свежие файлы не трогаем: пользователь мог только что сделать снимок.
     */
    suspend fun cleanupOrphans(referencedPaths: Set<String>) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - ORPHAN_AGE_MS
        for (dir in listOf(photosDir, File(context.filesDir, "voice-notes"), File(context.cacheDir, "outgoing"))) {
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff && file.absolutePath !in referencedPaths) {
                    file.delete()
                }
            }
        }
    }

    suspend fun loadBitmap(path: String, maxDimension: Int): Bitmap? =
        withContext(Dispatchers.IO) { decodePhoto(path, maxDimension) }

    companion object {
        private const val DIRECTORY = "photos"
        private const val MAX_IMPORT_BYTES = 30L * 1024L * 1024L
        private const val ORPHAN_AGE_MS = 24L * 60L * 60L * 1000L

        fun decodePhoto(path: String, maxDimension: Int): Bitmap? {
            val file = File(path)
            if (!file.isFile) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxDimension * 2 ||
                bounds.outHeight / sample > maxDimension * 2
            ) {
                sample *= 2
            }

            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeFile(path, options) ?: return null
            return applyExifRotation(path, decoded)
        }

        private fun applyExifRotation(path: String, bitmap: Bitmap): Bitmap {
            val orientation = runCatching {
                ExifInterface(path).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.postRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.postRotate(270f)
                    matrix.postScale(-1f, 1f)
                }
            }
            if (matrix.isIdentity) return bitmap
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                .also { if (it !== bitmap) bitmap.recycle() }
        }
    }
}
