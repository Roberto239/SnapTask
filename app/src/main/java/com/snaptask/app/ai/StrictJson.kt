package com.snaptask.app.ai

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject

/** JSONObject(String) accepts comments, single quotes and trailing input. Use a strict, bounded reader
 * for event documents and signed metadata. Only integral JSON numbers occur in these two formats. */
internal fun strictObject(text: String, maxChars: Int): JSONObject {
    require(text.length in 2..maxChars)
    return JsonReader(text.reader()).use { reader ->
        reader.isLenient = false
        val value = reader.value(0)
        require(value is JSONObject && reader.peek() == JsonToken.END_DOCUMENT)
        value
    }
}

private fun JsonReader.value(depth: Int): Any {
    require(depth <= 8)
    return when (peek()) {
        JsonToken.BEGIN_OBJECT -> {
            beginObject()
            val result = JSONObject()
            while (hasNext()) {
                val key = nextName()
                require(!result.has(key) && result.length() < 32)
                result.put(key, value(depth + 1))
            }
            endObject()
            result
        }
        JsonToken.BEGIN_ARRAY -> {
            beginArray()
            val result = JSONArray()
            while (hasNext()) {
                require(result.length() < 64)
                result.put(value(depth + 1))
            }
            endArray()
            result
        }
        JsonToken.STRING -> nextString()
        JsonToken.NULL -> { nextNull(); JSONObject.NULL }
        JsonToken.NUMBER -> nextString().toLong()
        JsonToken.BOOLEAN -> nextBoolean()
        else -> throw IllegalArgumentException()
    }
}

internal fun JSONObject.only(vararg names: String) {
    require(keys().asSequence().all { it in names })
}
