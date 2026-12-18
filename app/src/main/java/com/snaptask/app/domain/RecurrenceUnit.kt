package com.snaptask.app.domain

enum class RecurrenceUnit(val value: Int, val label: String) {
    NONE(0, "Нет"),
    DAILY(1, "Ежедневно"),
    WEEKLY(2, "Еженедельно"),
    MONTHLY(3, "Ежемесячно"),
    ;

    companion object {
        fun fromValue(value: Int): RecurrenceUnit = entries.firstOrNull { it.value == value } ?: NONE
    }
}
