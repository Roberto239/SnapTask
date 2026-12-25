package com.snaptask.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tasks",
    indices = [
        Index("categoryId"),
        Index("isCompleted"),
        Index("dueAt"),
        Index("createdAt"),
        Index("deletedAt"),
    ],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val notes: String = "",
    val categoryId: Long? = null,
    val priority: Int = 1,
    val isCompleted: Boolean = false,
    val completedAt: Long? = null,
    val dueAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val recognizedText: String = "",
    val recurrenceUnit: Int = 0,
    @ColumnInfo(defaultValue = "''") val reminderOffsets: String = "",
    val deletedAt: Long? = null,
    /** Relative to dueAt, so advancing a recurring class keeps the interval. */
    val durationMinutes: Int? = null,
    val recurrenceUntil: Long? = null,
    @ColumnInfo(defaultValue = "0") val yearAnchor: Int = 0,
    @ColumnInfo(defaultValue = "0") val escalationMinutes: Int = 0,
    val voicePath: String? = null,
    val sharedAt: Long? = null,
    @ColumnInfo(defaultValue = "''") val syncId: String = java.util.UUID.randomUUID().toString(),
)
