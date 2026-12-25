package com.snaptask.app.vlm

import java.nio.FloatBuffer

/**
 * Ограниченное декодирование: номер и разделители задаёт автомат, текст выбирается
 * из токенов строки. Даже при обрыве декодирования в разбор идут лишь законченные записи.
 */
internal class QwenOutput(private val tokenizer: QwenTokenizer, private val rows: List<String>) {
    private val pipe = tokenizer.encode("|").single()
    private val lineFeed = QwenTokenizer.NEWLINE_TOKEN
    private val answer = StringBuilder()
    private val field = ArrayList<Int>()
    private var detail = false
    private var row = 0
    // Словарь из всех строк снимка: модель может перенести детали из любой строки в описание.
    private val allowed = vocabulary(rows.joinToString(" "))
    var tokens = 0
        private set
    val text: String get() = answer.toString().trimEnd()

    private fun vocabulary(source: String): IntArray {
        val words = source.replace(Regex("""[^\p{L}\d.,:;– -]"""), " ").take(1600)
        val variants = listOf(
            words, words.lowercase(), EventValidation.sentenceCase(words),
            " -", "Преподаватель: ", "Кабинет ", "Аудитория ", "Адрес: ",
        )
        return variants.flatMap { tokenizer.encode(it).toList() }.distinct().toIntArray()
    }

    /** Возвращает очередную порцию на вход ONNX либо null после последней записи. */
    fun next(logits: FloatBuffer): IntArray? {
        val stop = if (detail) lineFeed else pipe
        var best = stop
        var score = logits[stop]
        if (detail) score = maxOf(score, logits[QwenTokenizer.EOS], logits[QwenTokenizer.EOT])
        val limit = if (detail) 28 else 16
        if (field.size < limit) {
            for (id in allowed) {
                if (field.size >= 2 && field.last() == id && field[field.lastIndex - 1] == id) continue
                if (logits[id] > score) {
                    score = logits[id]
                    best = id
                }
            }
        }
        tokens++
        if (best != stop) {
            field += best
            return intArrayOf(best)
        }
        val value = tokenizer.decode(field).trim().takeUnless { '\uFFFD' in it }.orEmpty()
        field.clear()
        if (!detail) {
            answer.append(row + 1).append('|').append(value).append('|')
            detail = true
            return intArrayOf(pipe)
        }
        answer.append(value).append('\n')
        row++
        if (row >= rows.size) return null
        detail = false
        return tokenizer.encode("\n${row + 1}|")
    }
}
