package com.snaptask.app.study

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.snaptask.app.ocr.OcrEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Imports a schedule chosen with the system file picker. Nothing leaves the device:
 * spreadsheets and calendars are parsed locally; a PDF without a text layer is rendered
 * and passed to the on-device OCR engine.
 */
@Singleton
class ScheduleImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val ocr: OcrEngine,
) {
    suspend fun read(uri: Uri, today: LocalDate = LocalDate.now()): List<ImportedClass> =
        withContext(Dispatchers.IO) {
            val name = displayName(uri).orEmpty().lowercase()
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
            val extension = name.substringAfterLast('.', "")
            val entries = when {
                extension == "pdf" || mime == "application/pdf" -> readPdf(uri, today)
                extension == "xlsx" || mime.contains("spreadsheetml") -> {
                    val bytes = readBytes(uri, ScheduleFormats.MAX_FILE_BYTES)
                    StudySchedule.fromRows(ScheduleFormats.parseXlsx(bytes), today)
                }
                extension == "ics" || mime.contains("calendar") -> {
                    val text = decodeText(readBytes(uri, ScheduleFormats.MAX_FILE_BYTES))
                    ScheduleFormats.parseIcs(text, today)
                }
                extension == "csv" || extension == "tsv" || extension == "txt" || mime.startsWith("text/") -> {
                    val text = decodeText(readBytes(uri, ScheduleFormats.MAX_FILE_BYTES))
                    val rows = ScheduleFormats.parseDelimited(text)
                    if (rows.size >= 2 && rows.any { it.size >= 2 }) {
                        StudySchedule.fromRows(rows, today).ifEmpty { StudySchedule.parse(text, today) }
                    } else StudySchedule.parse(text, today)
                }
                else -> {
                    // Some file providers report octet-stream for renamed text/CSV/ICS files.
                    val bytes = readBytes(uri, ScheduleFormats.MAX_FILE_BYTES)
                    if (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                        StudySchedule.fromRows(ScheduleFormats.parseXlsx(bytes), today)
                    } else {
                        val text = decodeText(bytes)
                        if (text.contains("BEGIN:VEVENT", ignoreCase = true)) ScheduleFormats.parseIcs(text, today)
                        else StudySchedule.parse(text, today)
                    }
                }
            }.distinctBy { Triple(it.event.date, it.event.time, it.event.title.lowercase()) }
                .take(StudySchedule.MAX_ENTRIES)
            require(entries.isNotEmpty()) {
                "В файле не найдено занятий с датой и временем. Поддерживаются ICS, XLSX, CSV и PDF."
            }
            entries
        }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun readBytes(uri: Uri, limit: Int): ByteArray {
        val input = context.contentResolver.openInputStream(uri) ?: error("Не удалось открыть файл")
        return input.use { readLimited(it, limit) }
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            require(total <= limit) { "Файл расписания слишком большой (до 15 МБ)" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun decodeText(bytes: ByteArray): String {
        val utf = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        if (utf != null && !utf.contains('\uFFFD')) return utf.removePrefix("\uFEFF")
        return runCatching { String(bytes, charset("windows-1251")) }.getOrElse { String(bytes, Charsets.UTF_8) }
    }

    // ---- PDF via on-device OCR -------------------------------------------------------------

    private suspend fun readPdf(uri: Uri, today: LocalDate): List<ImportedClass> {
        val resolver = context.contentResolver
        val descriptor = resolver.openFileDescriptor(uri, "r") ?: error("Не удалось открыть PDF")
        descriptor.use { fd ->
            // Opening the renderer validates the file and gives us a bounded page count.
            PdfRenderer(fd).use { renderer ->
                require(renderer.pageCount in 1..MAX_PDF_PAGES) {
                    "Поддерживаются PDF расписания до $MAX_PDF_PAGES страниц"
                }
                val text = buildString {
                    for (index in 0 until renderer.pageCount) {
                        renderer.openPage(index).use { page ->
                            val scale = 1.8f
                            val width = (page.width * scale).toInt().coerceIn(320, 2200)
                            val height = (page.height * scale).toInt().coerceIn(320, 3000)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val file = File(context.cacheDir, "pdf-${UUID.randomUUID()}.jpg")
                                try {
                                    file.outputStream().use {
                                        require(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it))
                                    }
                                    appendLine(ocr.recognize(file.absolutePath).text)
                                } finally {
                                    file.delete()
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
                val parsed = StudySchedule.parse(text, today)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        error("В PDF не удалось распознать расписание. Попробуйте более чёткий файл или импортируйте ICS/XLSX.")
    }

    private companion object {
        const val MAX_PDF_PAGES = 8
    }
}
