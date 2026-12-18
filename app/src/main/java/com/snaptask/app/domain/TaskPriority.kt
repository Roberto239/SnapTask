package com.snaptask.app.domain

enum class TaskPriority(val value: Int, val label: String) {
    LOW(0, "Низкий"),
    NORMAL(1, "Обычный"),
    HIGH(2, "Высокий"),
    URGENT(3, "Срочный"),
    ;

    companion object {
        fun fromValue(value: Int): TaskPriority = entries.firstOrNull { it.value == value } ?: NORMAL
    }
}
