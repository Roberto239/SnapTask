package com.snaptask.app.audio

import java.io.File

internal data class SpeechVoice(
    val name: String,
    val language: String,
    val country: String,
    val quality: Int,
    val needsNetwork: Boolean,
    val installed: Boolean,
)

internal fun offlineRussianVoice(voices: List<SpeechVoice>): SpeechVoice? =
    voices.filter { it.language == "ru" && !it.needsNetwork && it.installed }
        .maxWithOrNull(compareBy<SpeechVoice> { it.country == "RU" }.thenBy { it.quality })

/** Split on a word boundary when possible. Never cut a UTF-16 surrogate pair in half. */
internal fun speechChunks(text: String, limit: Int): List<String> = buildList {
    require(limit >= 2)
    var start = 0
    while (start < text.length) {
        var end = (start + limit).coerceAtMost(text.length)
        if (end < text.length) {
            val split = (end - 1 downTo start + limit / 2).firstOrNull { text[it].isWhitespace() }
            if (split != null) end = split + 1
            if (text[end - 1].isHighSurrogate()) end--
        }
        val chunk = text.substring(start, end).trim()
        if (chunk.isNotEmpty()) add(chunk)
        start = end
    }
}

internal const val VOICE_DIRECTORY = "voice-notes"

internal fun localVoiceFile(filesDir: File, path: String): File? = runCatching {
    val dir = File(filesDir, VOICE_DIRECTORY).canonicalFile
    File(path).canonicalFile.takeIf {
        it.parentFile == dir && it.extension.equals("m4a", ignoreCase = true) && it.isFile && it.length() > 0
    }
}.getOrNull()
