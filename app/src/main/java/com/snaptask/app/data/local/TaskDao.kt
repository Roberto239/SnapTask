package com.snaptask.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

private const val TASK_WITH_DETAILS = """
    SELECT tasks.*, categories.name AS categoryName, categories.color AS categoryColor,
        (SELECT COUNT(*) FROM checklist_items c WHERE c.taskId = tasks.id) AS checklistTotal,
        (SELECT COUNT(*) FROM checklist_items c WHERE c.taskId = tasks.id AND c.isDone = 1) AS checklistDone
    FROM tasks LEFT JOIN categories ON tasks.categoryId = categories.id
"""

@Dao
interface TaskDao {

    @Query(
        TASK_WITH_DETAILS + """
        WHERE tasks.deletedAt IS NULL
        ORDER BY tasks.isCompleted ASC, tasks.dueAt IS NULL, tasks.dueAt ASC,
                 tasks.priority DESC, tasks.createdAt DESC
        """,
    )
    fun observeTasks(): Flow<List<TaskWithCategory>>

    @Query(
        TASK_WITH_DETAILS + """
        WHERE tasks.deletedAt IS NOT NULL
        ORDER BY tasks.deletedAt DESC
        """,
    )
    fun observeDeletedTasks(): Flow<List<TaskWithCategory>>

    @Query(
        TASK_WITH_DETAILS + """
        WHERE tasks.id = :id AND tasks.deletedAt IS NULL
        """,
    )
    fun observeTask(id: Long): Flow<TaskWithCategory?>

    @Query(
        TASK_WITH_DETAILS + """
        WHERE tasks.id = :id AND tasks.deletedAt IS NULL
        """,
    )
    suspend fun getTask(id: Long): TaskWithCategory?

    @Query("SELECT * FROM tasks")
    suspend fun getAllTasks(): List<TaskEntity>

    @Query("SELECT voicePath FROM tasks WHERE voicePath IS NOT NULL")
    suspend fun allVoicePaths(): List<String>

    @Query("UPDATE tasks SET updatedAt = :now WHERE id = (SELECT taskId FROM checklist_items WHERE id = :itemId)")
    suspend fun touchChecklist(itemId: Long, now: Long)

    @Query("UPDATE tasks SET sharedAt=:now, updatedAt=:now WHERE id=:id AND deletedAt IS NULL")
    suspend fun markShared(id: Long, now: Long)

    @Insert
    suspend fun insert(task: TaskEntity): Long

    @Update
    suspend fun update(task: TaskEntity)

    @Query(
        "UPDATE tasks SET isCompleted = :completed, completedAt = :completedAt, " +
            "updatedAt = :now WHERE id = :id",
    )
    suspend fun setCompleted(id: Long, completed: Boolean, completedAt: Long?, now: Long)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE tasks SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: Long, now: Long)

    @Query("UPDATE tasks SET deletedAt = NULL, updatedAt = :now WHERE id = :id")
    suspend fun restore(id: Long, now: Long)

    @Query("UPDATE tasks SET dueAt = :dueAt, updatedAt = :now WHERE id = :id")
    suspend fun updateDueAt(id: Long, dueAt: Long, now: Long)

    @Query("DELETE FROM tasks WHERE deletedAt IS NOT NULL")
    suspend fun clearTrash()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllReplacing(tasks: List<TaskEntity>)

    @Query("DELETE FROM tasks")
    suspend fun deleteAll()
}
