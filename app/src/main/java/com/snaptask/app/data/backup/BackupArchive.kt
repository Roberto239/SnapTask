package com.snaptask.app.data.backup

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Разобранный архив резервной копии: JSON и распакованные во временную папку фото. */
data class ParsedBackup(
    val payload: BackupPayload,
    val photos: Map<String, File>,
    val recordings: Map<String, File> = emptyMap(),
)

/**
 * Чистый (без Android) писатель/читатель zip-архива резервной копии SnapTask.
 * Внутри: backup.json и photos/<безопасное имя>.
 */
object BackupArchive {

    const val JSON_ENTRY = "backup.json"
    const val PHOTO_PREFIX = "photos/"
    const val VOICE_PREFIX = "voice/"

    private const val MAX_JSON_BYTES = 32 * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 30 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 600L * 1024 * 1024
    private const val BUFFER_SIZE = 64 * 1024
    private val SAFE_FILE_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,120}$")

    fun write(output: OutputStream, payload: BackupPayload, photos: Map<String, File>) {
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            val json = BackupCodec.encode(payload).toByteArray(Charsets.UTF_8)
            require(json.size <= MAX_JSON_BYTES) { "Список задач слишком большой для архива" }
            var total = json.size.toLong()
            zip.putNextEntry(ZipEntry(JSON_ENTRY))
            zip.write(json)
            zip.closeEntry()

            val entries = payload.attachments.map { it.file } + payload.tasks.mapNotNull { it.recordingFile }
            entries.forEach { name ->
                val file = requireNotNull(photos[name]) { "Вложение недоступно" }
                total += file.length()
                require(file.isFile && file.length() <= MAX_PHOTO_BYTES && total <= MAX_TOTAL_BYTES) {
                    "Превышен размер резервной копии или нет файла вложения"
                }
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { input ->
                    input.copyTo(zip, BUFFER_SIZE)
                }
                zip.closeEntry()
            }
        }
    }

    /**
     * Читает архив. Не доверяет именам записей: фото распаковываются только
     * под именами из [SAFE_FILE_NAME] и только внутрь [tempDir]; размеры ограничены.
     */
    fun read(input: InputStream, tempDir: File): ParsedBackup {
        val photosDir = File(tempDir, "photos").apply { mkdirs() }
        val photos = LinkedHashMap<String, File>()
        val recordings = LinkedHashMap<String, File>()
        val audioDir = File(tempDir, "voice").apply { mkdirs() }
        var jsonBytes: ByteArray? = null
        var totalBytes = 0L

        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = try {
                    zip.nextEntry
                } catch (e: ZipException) {
                    throw IllegalArgumentException("Повреждённый zip-архив: ${e.message}")
                } ?: break
                val name = entry.name
                when {
                    name == JSON_ENTRY -> {
                        if (jsonBytes != null) {
                            throw IllegalArgumentException("В архиве несколько файлов backup.json")
                        }
                        jsonBytes = readLimited(zip, MAX_JSON_BYTES, "backup.json")
                        totalBytes += jsonBytes.size
                    }
                    !entry.isDirectory && (name.startsWith(PHOTO_PREFIX) || name.startsWith(VOICE_PREFIX)) -> {
                        val isVoice = name.startsWith(VOICE_PREFIX)
                        val targetFiles = if (isVoice) recordings else photos
                        val fileName = name.substringAfter('/')
                        if (!SAFE_FILE_NAME.matches(fileName)) {
                            throw IllegalArgumentException("Недопустимое имя файла в архиве: $name")
                        }
                        if (targetFiles.containsKey(name)) {
                            throw IllegalArgumentException("Дубликат файла в архиве: $name")
                        }
                        val target = File(if (isVoice) audioDir else photosDir, fileName)
                        val written = copyLimited(zip, target, MAX_PHOTO_BYTES, name)
                        totalBytes += written
                        if (totalBytes > MAX_TOTAL_BYTES) {
                            target.delete()
                            throw IllegalArgumentException("Архив слишком большой")
                        }
                        targetFiles[name] = target
                    }
                    else -> {
                        // Неизвестные записи пропускаем, но не даём им раздуть архив.
                        totalBytes += skipLimited(zip, MAX_TOTAL_BYTES - totalBytes)
                        if (totalBytes > MAX_TOTAL_BYTES) {
                            throw IllegalArgumentException("Архив слишком большой")
                        }
                    }
                }
                require(totalBytes <= MAX_TOTAL_BYTES) { "Архив слишком большой" }
                zip.closeEntry()
            }
        }

        val rawJson = jsonBytes
            ?: throw IllegalArgumentException("В архиве нет backup.json — это не резервная копия SnapTask")
        val payload = BackupCodec.decode(rawJson.toString(Charsets.UTF_8))
        require(payload.attachments.all { it.file in photos } &&
            payload.tasks.all { it.recordingFile == null || it.recordingFile in recordings }
        ) { "В архиве отсутствуют вложения" }
        return ParsedBackup(payload = payload, photos = photos, recordings = recordings)
    }

    private fun readLimited(input: InputStream, limit: Int, what: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                throw IllegalArgumentException("Файл $what в архиве слишком большой")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun copyLimited(input: InputStream, target: File, limit: Int, what: String): Long {
        var total = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        FileOutputStream(target).use { output ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) {
                    throw IllegalArgumentException("Файл $what в архиве слишком большой")
                }
                output.write(buffer, 0, read)
            }
        }
        return total
    }

    private fun skipLimited(input: InputStream, limit: Long): Long {
        var total = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                throw IllegalArgumentException("Архив слишком большой")
            }
        }
        return total
    }
}
