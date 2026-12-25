package com.snaptask.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChecklistDao {

    @Query("SELECT * FROM checklist_items WHERE taskId = :taskId ORDER BY sortOrder ASC, id ASC")
    fun observeForTask(taskId: Long): Flow<List<ChecklistItemEntity>>

    @Query("SELECT * FROM checklist_items WHERE taskId = :taskId ORDER BY sortOrder, id")
    suspend fun getForTask(taskId: Long): List<ChecklistItemEntity>

    @Query("SELECT * FROM checklist_items ORDER BY taskId ASC, sortOrder ASC, id ASC")
    suspend fun getAll(): List<ChecklistItemEntity>

    @Insert
    suspend fun insertAll(items: List<ChecklistItemEntity>)

    @Query("DELETE FROM checklist_items WHERE taskId = :taskId")
    suspend fun deleteForTask(taskId: Long)

    @Query("UPDATE checklist_items SET isDone = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)

    @Query("UPDATE checklist_items SET isDone = 0 WHERE taskId = :taskId")
    suspend fun resetForTask(taskId: Long)

    @Query("DELETE FROM checklist_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM checklist_items")
    suspend fun deleteAll()
}
