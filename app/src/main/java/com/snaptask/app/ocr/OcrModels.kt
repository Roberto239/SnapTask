package com.snaptask.app.ocr

data class OcrLine(
    val text: String,
    val confidence: Float,
)

data class OcrResult(
    val text: String,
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
