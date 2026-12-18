package com.snaptask.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.snaptask.app.domain.TaskPriority

fun TaskPriority.color(): Color = when (this) {
    TaskPriority.LOW -> PriorityLow
    TaskPriority.NORMAL -> PriorityNormal
    TaskPriority.HIGH -> PriorityHigh
    TaskPriority.URGENT -> PriorityUrgent
}
