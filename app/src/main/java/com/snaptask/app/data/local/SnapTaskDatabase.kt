package com.snaptask.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        TaskEntity::class,
        CategoryEntity::class,
        ChecklistItemEntity::class,
        ReminderEntity::class,
        AttachmentEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class SnapTaskDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun categoryDao(): CategoryDao
    abstract fun checklistDao(): ChecklistDao
    abstract fun attachmentDao(): AttachmentDao
}
