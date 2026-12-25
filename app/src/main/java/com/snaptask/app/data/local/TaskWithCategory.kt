package com.snaptask.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded

data class TaskWithCategory(
    @Embedded val task: TaskEntity,
    @ColumnInfo(name = "categoryName") val categoryName: String? = null,
    @ColumnInfo(name = "categoryColor") val categoryColor: Long? = null,
    val checklistTotal: Int = 0,
    val checklistDone: Int = 0,
)
