package com.snaptask.app.vlm

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.regex.Pattern

/**
 * Компактный BPE-токенизатор Qwen3 (byte-level BPE + GPT-2 pre-tokenization).
 * Данные лежат в assets/qwen: tokens.txt (id по строкам) и merges.txt (пары слияний).
 * Специальные токены (<|im_start|> и т.п.) вставляются движком напрямую по id.
 */
class QwenTokenizer(
    private val tokens: List<String>,
    mergeLines: List<String>,
) {
    private val byteIds = IntArray(256)
    // После построения BPE нужны лишь 256 начальных символов и пары (ранг, id).
    private val merges = HashMap<Long, Long>(mergeLines.size * 4 / 3 + 1)
    private val encoder: Pattern = Pattern.compile(
        "(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}| ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+",
        // Android не поддерживает Pattern.UNICODE_CHARACTER_CLASS, а \p{L}/\p{N} работают и без него.
        Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
    )

    init {
        val vocab = HashMap<String, Int>(tokens.size * 4 / 3 + 1)
        tokens.forEachIndexed { id, token ->
            if (token.isNotEmpty()) vocab[token] = id
        }
        for (byte in byteIds.indices) byteIds[byte] = vocab[BYTE_TO_CHAR[byte].toString()] ?: -1
        mergeLines.forEachIndexed { rank, line ->
            val space = line.indexOf(' ')
            if (space <= 0) return@forEachIndexed
            val left = line.substring(0, space)
            val right = line.substring(space + 1)
            val leftId = vocab[left] ?: return@forEachIndexed
            val rightId = vocab[right] ?: return@forEachIndexed
            val merged = vocab[left + right] ?: return@forEachIndexed
            val key = pairKey(leftId, rightId)
            merges[key] = pairKey(rank, merged)
        }
    }

    fun encode(text: String): IntArray {
        if (text.isEmpty()) return IntArray(0)
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
        val result = ArrayList<Int>(normalized.length + 8)
        val matcher = encoder.matcher(normalized)
        while (matcher.find()) {
            val piece = matcher.group()
            val ids = ArrayList<Int>(piece.length)
            val bytes = piece.toByteArray(StandardCharsets.UTF_8)
            for (byte in bytes) {
                val id = byteIds[byte.toInt() and 0xFF]
                check(id >= 0) { "В словаре Qwen отсутствует байтовый символ" }
                ids += id
            }
            merge(ids)
            result += ids
        }
        return result.toIntArray()
    }

    fun decode(ids: List<Int>): String {
        val bytes = java.io.ByteArrayOutputStream(ids.size * 3)
        for (id in ids) {
            val token = tokens.getOrNull(id) ?: continue
            for (char in token) {
                val code = char.code
                if (code >= CHAR_TO_BYTE.size) continue
                val byte = CHAR_TO_BYTE[code]
                if (byte >= 0) bytes.write(byte)
            }
        }
        return String(bytes.toByteArray(), StandardCharsets.UTF_8)
    }

    private fun merge(ids: ArrayList<Int>) {
        if (ids.size < 2) return
        while (ids.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestKey = 0L
            for (i in 0 until ids.size - 1) {
                val key = pairKey(ids[i], ids[i + 1])
                val rank = (merges[key]?.ushr(32) ?: continue).toInt()
                if (rank < bestRank) {
                    bestRank = rank
                    bestKey = key
                }
            }
            if (bestRank == Int.MAX_VALUE) return
            val mergedId = merges[bestKey]?.toInt() ?: return
            val next = ArrayList<Int>(ids.size)
            var i = 0
            while (i < ids.size) {
                if (i < ids.size - 1 && pairKey(ids[i], ids[i + 1]) == bestKey) {
                    next += mergedId
                    i += 2
                } else {
                    next += ids[i]
                    i++
                }
            }
            ids.clear()
            ids.addAll(next)
        }
    }

    private fun pairKey(left: Int, right: Int): Long =
        (left.toLong() shl 32) or (right.toLong() and 0xFFFFFFFFL)

    companion object {
        const val VOCAB_SIZE = 151_643
        const val ADDED_TOKEN_START = 151_643
        const val IM_START = 151_644
        const val IM_END = 151_645
        const val EOT = 151_643
        const val EOS = 151_645
        const val THINK_OPEN = 151_667
        const val THINK_CLOSE = 151_668
        const val NEWLINE_TOKEN = 198

        private val BYTE_TO_CHAR = CharArray(256)
        private val CHAR_TO_BYTE = IntArray(512) { -1 }

        init {
            val direct = BooleanArray(256)
            for (b in 33..126) direct[b] = true
            for (b in 161..172) direct[b] = true
            for (b in 174..255) direct[b] = true
            var extra = 0
            for (b in 0..255) {
                val code = if (direct[b]) b else 256 + extra++
                BYTE_TO_CHAR[b] = code.toChar()
                CHAR_TO_BYTE[code] = b
            }
        }
    }
}
