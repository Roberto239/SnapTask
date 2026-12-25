package com.snaptask.app.data.backup

/** Данные резервной копии SnapTask (backup.json внутри zip-архива). */
data class BackupPayload(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: Long,
    val categories: List<BackupCategory>,
    val tasks: List<BackupTask>,
    val checklist: List<BackupChecklistItem>,
    val attachments: List<BackupAttachment>,
) {
    companion object {
        const val FORMAT = "snaptask-backup"
        const val VERSION = 2
    }
}

data class BackupCategory(
    val id: Long,
    val name: String,
    val color: Long,
    val sortOrder: Int,
)

data class BackupTask(
    val id: Long,
    val title: String,
    val notes: String,
    val categoryId: Long?,
    val priority: Int,
    val isCompleted: Boolean,
    val completedAt: Long?,
    val dueAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val recognizedText: String,
    val recurrenceUnit: Int,
    val reminderOffsets: String,
    val deletedAt: Long?,
    val durationMinutes: Int? = null,
    val recurrenceUntil: Long? = null,
    val yearAnchor: Int = 0,
    val escalationMinutes: Int = 0,
    val sharedAt: Long? = null,
    val syncId: String = "",
    val recordingFile: String? = null,
)

data class BackupChecklistItem(
    val taskId: Long,
    val text: String,
    val isDone: Boolean,
    val sortOrder: Int,
)

data class BackupAttachment(
    val taskId: Long,
    val file: String,
    val mimeType: String = "image/jpeg",
    val createdAt: Long,
)

/**
 * Чистый (без Android) JSON-кодек резервной копии. Формат фиксированный,
 * поэтому достаточно собственного компактного парсера без внешних зависимостей.
 */
object BackupCodec {

    fun encode(payload: BackupPayload): String {
        val sb = StringBuilder(payload.tasks.size * 256 + 512)
        sb.append("{\"format\":").append(MiniJson.quote(payload.format))
        sb.append(",\"version\":").append(payload.version)
        sb.append(",\"exportedAt\":").append(payload.exportedAt)

        sb.append(",\"categories\":[")
        payload.categories.forEachIndexed { index, category ->
            if (index > 0) sb.append(',')
            sb.append("{\"id\":").append(category.id)
            sb.append(",\"name\":").append(MiniJson.quote(category.name))
            sb.append(",\"color\":").append(category.color)
            sb.append(",\"sortOrder\":").append(category.sortOrder)
            sb.append('}')
        }

        sb.append("],\"tasks\":[")
        payload.tasks.forEachIndexed { index, task ->
            if (index > 0) sb.append(',')
            sb.append("{\"id\":").append(task.id)
            sb.append(",\"title\":").append(MiniJson.quote(task.title))
            sb.append(",\"notes\":").append(MiniJson.quote(task.notes))
            sb.append(",\"categoryId\":").append(nullableLong(task.categoryId))
            sb.append(",\"priority\":").append(task.priority)
            sb.append(",\"isCompleted\":").append(task.isCompleted)
            sb.append(",\"completedAt\":").append(nullableLong(task.completedAt))
            sb.append(",\"dueAt\":").append(nullableLong(task.dueAt))
            sb.append(",\"createdAt\":").append(task.createdAt)
            sb.append(",\"updatedAt\":").append(task.updatedAt)
            sb.append(",\"recognizedText\":").append(MiniJson.quote(task.recognizedText))
            sb.append(",\"recurrenceUnit\":").append(task.recurrenceUnit)
            sb.append(",\"reminderOffsets\":").append(MiniJson.quote(task.reminderOffsets))
            sb.append(",\"deletedAt\":").append(nullableLong(task.deletedAt))
            sb.append(",\"durationMinutes\":").append(task.durationMinutes)
            sb.append(",\"recurrenceUntil\":").append(nullableLong(task.recurrenceUntil))
            sb.append(",\"yearAnchor\":").append(task.yearAnchor)
            sb.append(",\"escalationMinutes\":").append(task.escalationMinutes)
            sb.append(",\"sharedAt\":").append(nullableLong(task.sharedAt))
            sb.append(",\"syncId\":").append(MiniJson.quote(task.syncId))
            task.recordingFile?.let { sb.append(",\"recordingFile\":").append(MiniJson.quote(it)) }
            sb.append('}')
        }

        sb.append("],\"checklist\":[")
        payload.checklist.forEachIndexed { index, item ->
            if (index > 0) sb.append(',')
            sb.append("{\"taskId\":").append(item.taskId)
            sb.append(",\"text\":").append(MiniJson.quote(item.text))
            sb.append(",\"isDone\":").append(item.isDone)
            sb.append(",\"sortOrder\":").append(item.sortOrder)
            sb.append('}')
        }

        sb.append("],\"attachments\":[")
        payload.attachments.forEachIndexed { index, attachment ->
            if (index > 0) sb.append(',')
            sb.append("{\"taskId\":").append(attachment.taskId)
            sb.append(",\"file\":").append(MiniJson.quote(attachment.file))
            sb.append(",\"mimeType\":").append(MiniJson.quote(attachment.mimeType))
            sb.append(",\"createdAt\":").append(attachment.createdAt)
            sb.append('}')
        }

        sb.append("]}")
        return sb.toString()
    }

    fun decode(raw: String): BackupPayload {
        val root = MiniJson.parse(raw).asObject("Корень резервной копии")
        val format = root.string("format")
        if (format != BackupPayload.FORMAT) {
            throw IllegalArgumentException("Это не резервная копия SnapTask")
        }
        val version = root.int("version")
        if (version !in 1..BackupPayload.VERSION) {
            throw IllegalArgumentException("Неподдерживаемая версия резервной копии: $version")
        }
        return BackupPayload(
            format = format,
            version = version,
            exportedAt = root.longOr("exportedAt", 0L),
            categories = root.array("categories").mapIndexed { index, item ->
                val obj = item.asObject("categories[$index]")
                BackupCategory(
                    id = obj.long("id"),
                    name = obj.string("name"),
                    color = obj.long("color"),
                    sortOrder = obj.intOr("sortOrder", 0),
                )
            },
            tasks = root.array("tasks").mapIndexed { index, item ->
                val obj = item.asObject("tasks[$index]")
                BackupTask(
                    id = obj.long("id"),
                    title = obj.string("title"),
                    notes = obj.stringOr("notes", ""),
                    categoryId = obj.optLong("categoryId"),
                    priority = obj.intOr("priority", 1),
                    isCompleted = obj.boolOr("isCompleted", false),
                    completedAt = obj.optLong("completedAt"),
                    dueAt = obj.optLong("dueAt"),
                    createdAt = obj.longOr("createdAt", 0L),
                    updatedAt = obj.longOr("updatedAt", 0L),
                    recognizedText = obj.stringOr("recognizedText", ""),
                    recurrenceUnit = obj.intOr("recurrenceUnit", 0),
                    reminderOffsets = obj.stringOr("reminderOffsets", ""),
                    deletedAt = obj.optLong("deletedAt"),
                    durationMinutes = obj.optLong("durationMinutes")?.takeIf { it in 1..1440 }?.toInt(),
                    recurrenceUntil = obj.optLong("recurrenceUntil"),
                    yearAnchor = obj.intOr("yearAnchor", 0).takeIf { it in 101..1231 } ?: 0,
                    escalationMinutes = obj.intOr("escalationMinutes", 0).takeIf { it in setOf(5, 10, 15) } ?: 0,
                    sharedAt = obj.optLong("sharedAt"),
                    syncId = obj.stringOr("syncId", ""),
                    recordingFile = obj["recordingFile"] as? String,
                )
            },
            checklist = root.array("checklist").mapIndexed { index, item ->
                val obj = item.asObject("checklist[$index]")
                BackupChecklistItem(
                    taskId = obj.long("taskId"),
                    text = obj.string("text"),
                    isDone = obj.boolOr("isDone", false),
                    sortOrder = obj.intOr("sortOrder", 0),
                )
            },
            attachments = root.array("attachments").mapIndexed { index, item ->
                val obj = item.asObject("attachments[$index]")
                BackupAttachment(
                    taskId = obj.long("taskId"),
                    file = obj.string("file"),
                    mimeType = obj.stringOr("mimeType", "image/jpeg"),
                    createdAt = obj.longOr("createdAt", 0L),
                )
            },
        )
    }

    private fun nullableLong(value: Long?): String = value?.toString() ?: "null"
}

private fun Any?.asObject(context: String): Map<*, *> =
    this as? Map<*, *> ?: throw IllegalArgumentException("Повреждённый JSON: $context")

private fun Map<*, *>.string(key: String): String =
    this[key] as? String ?: throw IllegalArgumentException("В резервной копии нет поля «$key»")

private fun Map<*, *>.stringOr(key: String, default: String): String = this[key] as? String ?: default

private fun Map<*, *>.long(key: String): Long =
    (this[key] as? Number)?.toLong() ?: throw IllegalArgumentException("В резервной копии нет числа «$key»")

private fun Map<*, *>.longOr(key: String, default: Long): Long = (this[key] as? Number)?.toLong() ?: default

private fun Map<*, *>.optLong(key: String): Long? = (this[key] as? Number)?.toLong()

private fun Map<*, *>.int(key: String): Int =
    (this[key] as? Number)?.toInt() ?: throw IllegalArgumentException("В резервной копии нет числа «$key»")

private fun Map<*, *>.intOr(key: String, default: Int): Int = (this[key] as? Number)?.toInt() ?: default

private fun Map<*, *>.boolOr(key: String, default: Boolean): Boolean = this[key] as? Boolean ?: default

private fun Map<*, *>.array(key: String): List<*> =
    this[key] as? List<*> ?: throw IllegalArgumentException("В резервной копии нет списка «$key»")

/** Минимальный JSON-писатель/парсер для резервной копии. */
internal object MiniJson {

    fun quote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch < ' ') {
                    sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.atEnd()) parser.fail("Лишние символы после JSON")
        return value
    }

    private class Parser(private val text: String) {
        private var index = 0
        private var depth = 0

        fun atEnd(): Boolean = index >= text.length

        fun fail(message: String): Nothing =
            throw IllegalArgumentException("Повреждённый JSON: $message (позиция $index)")

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (index >= text.length) fail("Неожиданный конец файла")
            return when (val ch = text[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> fail("Неожиданный символ '$ch'")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            enter()
            index++ // {
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == '}') {
                index++
                depth--
                return result
            }
            while (true) {
                skipWhitespace()
                if (index >= text.length || text[index] != '"') fail("Ожидалось имя поля")
                val key = parseString()
                skipWhitespace()
                if (index >= text.length || text[index] != ':') fail("Ожидалось ':'")
                index++
                result[key] = parseValue()
                skipWhitespace()
                if (index >= text.length) fail("Неожиданный конец объекта")
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        depth--
                        return result
                    }
                    else -> fail("Ожидалась ',' или '}'")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            enter()
            index++ // [
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == ']') {
                index++
                depth--
                return result
            }
            while (true) {
                result += parseValue()
                skipWhitespace()
                if (index >= text.length) fail("Неожиданный конец массива")
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        depth--
                        return result
                    }
                    else -> fail("Ожидалась ',' или ']'")
                }
            }
        }

        private fun enter() {
            depth++
            if (depth > 64) fail("Слишком большая вложенность")
        }

        private fun parseString(): String {
            index++ // opening quote
            val sb = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (index >= text.length) fail("Незавершённая escape-последовательность")
                        when (val escaped = text[index++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) fail("Неполный \\u-код")
                                val hex = text.substring(index, index + 4)
                                val code = hex.toIntOrNull(16) ?: fail("Неверный \\u-код")
                                sb.append(code.toChar())
                                index += 4
                            }
                            else -> fail("Неизвестная escape-последовательность \\$escaped")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            fail("Незавершённая строка")
        }

        private fun parseBoolean(): Boolean = when {
            text.startsWith("true", index) -> {
                index += 4
                true
            }
            text.startsWith("false", index) -> {
                index += 5
                false
            }
            else -> fail("Неверное логическое значение")
        }

        private fun parseNull(): Any? {
            if (!text.startsWith("null", index)) fail("Неверное значение null")
            index += 4
            return null
        }

        private fun parseNumber(): Any {
            val start = index
            if (text[index] == '-') index++
            val digitsStart = index
            while (index < text.length && text[index] in '0'..'9') index++
            if (index == digitsStart) fail("Неверное число")
            var isFloat = false
            if (index < text.length && text[index] == '.') {
                isFloat = true
                index++
                val fractionStart = index
                while (index < text.length && text[index] in '0'..'9') index++
                if (index == fractionStart) fail("Неверная дробная часть")
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                isFloat = true
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                val expStart = index
                while (index < text.length && text[index] in '0'..'9') index++
                if (index == expStart) fail("Неверная экспонента")
            }
            val raw = text.substring(start, index)
            if (!isFloat) {
                raw.toLongOrNull()?.let { return it }
            }
            return raw.toDoubleOrNull() ?: fail("Неверное число")
        }
    }
}
