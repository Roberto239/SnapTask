package com.snaptask.app.ocr

/**
 * Оценка качества распознанного текста. Нужна, чтобы отличить нормальный
 * печатный OCR от мусора на рукописи и подключить PARSeq-S как fallback.
 */
object OcrQuality {

    data class Assessment(
        val meaningfulLines: Int,
        val totalLines: Int,
        val score: Float,
    ) {
        val needsFallback: Boolean
            get() = totalLines == 0 || meaningfulLines == 0 || score < 0.5f
    }

    fun assess(text: String): Assessment {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return Assessment(0, 0, 0f)
        val meaningful = lines.count { HandwritingText.isPlausibleText(it) }
        return Assessment(
            meaningfulLines = meaningful,
            totalLines = lines.size,
            score = meaningful.toFloat() / lines.size,
        )
    }

    fun needsFallback(text: String): Boolean = assess(text).needsFallback

    internal fun shouldRetry(line: OcrLine, dense: Boolean, height: Int): Boolean {
        val box = line.box ?: return false
        if (box.width < 24 || box.height < 10 || box.width < .75f * box.height) return false
        if (dense && (OcrLayout.edgeIcon(box, height) || box.width < 1.6f * box.height)) return false
        if (line.text.isNotEmpty() && OcrLayout.isNoise(line.text)) return false
        if (line.confidence >= .94f && line.text.isNotBlank()) return false
        return if (dense) line.confidence < .82f else shouldTryFallback(assess(line.text), line.confidence)
    }

    /** Порог средней уверенности PP-OCR, ниже которого стоит проверить рукописный fallback. */
    const val FALLBACK_CONFIDENCE_TRIGGER = 0.9f

    /** Минимальная уверенность PARSeq, при которой он может заменить не менее «осмысленный» PP-OCR. */
    const val FALLBACK_CONFIDENCE_MIN = 0.85f

    /**
     * Стоит ли запускать PARSeq: явный мусор, не все строки осмысленны или низкая уверенность PP-OCR.
     * На рукописи PP-OCR иногда выдаёт правдоподобные по форме, но бессмысленные слова
     * с невысокой уверенностью — одного score < 0.5 для них недостаточно.
     */
    fun shouldTryFallback(assessment: Assessment, confidence: Float): Boolean =
        assessment.needsFallback || assessment.score < 1f || confidence < FALLBACK_CONFIDENCE_TRIGGER

    /**
     * Заменять ли результат PP-OCR рукописным: либо PARSeq дал больше осмысленных строк,
     * либо столько же, но заметно увереннее.
     */
    fun preferFallback(
        pp: Assessment,
        ppConfidence: Float,
        fallback: Assessment,
        fallbackConfidence: Float,
    ): Boolean {
        if (fallback.meaningfulLines > pp.meaningfulLines) return true
        return fallback.meaningfulLines == pp.meaningfulLines &&
            fallback.meaningfulLines > 0 &&
            fallbackConfidence >= FALLBACK_CONFIDENCE_MIN &&
            fallbackConfidence > ppConfidence + 0.05f
    }
}
