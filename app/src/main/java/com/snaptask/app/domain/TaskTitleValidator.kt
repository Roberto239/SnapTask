package com.snaptask.app.domain

object TaskTitleValidator {
    const val MAX_LENGTH = 120

    private val WHITESPACE = Regex("\\s+")

    fun normalize(title: String): String = title.trim().replace(WHITESPACE, " ")

    fun isValid(title: String): Boolean {
        val normalized = normalize(title)
        return normalized.isNotEmpty() && normalized.length <= MAX_LENGTH
    }
}
