package com.snaptask.app.domain

enum class TaskFilter(val label: String) {
    TODAY("Сегодня"),
    OVERDUE("Просрочено"),
    ALL("Все"),
    COMPLETED("Выполненные"),
    DELETED("Удалённые"),
}
