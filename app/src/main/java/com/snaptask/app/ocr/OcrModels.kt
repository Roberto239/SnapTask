package com.snaptask.app.ocr

data class OcrLine(
    val text: String,
    val confidence: Float,
    /** Координаты в декодированном, повёрнутом по EXIF изображении; правый и нижний края исключены. */
    val box: TextBox? = null,
)

data class OcrResult(
    /** Документ для анализа: одна строка на запись таблицы, ячейки разделены « | ». */
    val text: String,
    /** Исходные фрагменты с геометрией, до удаления элементов интерфейса. */
    val lines: List<OcrLine>,
    val confidence: Float,
    val durationMs: Long,
) {
    val isEmpty: Boolean get() = text.isBlank()

    companion object {
        val EMPTY = OcrResult("", emptyList(), 0f, 0L)
    }
}

interface OcrEngine {
    suspend fun recognize(imagePath: String): OcrResult

    /** Неблокирующая выгрузка ONNX-сессий из памяти (idle/trim). */
    fun release(reason: String) = Unit
}
