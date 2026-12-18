package com.snaptask.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {

    @Query(
        """
        SELECT tasks.*, categories.name AS categoryName, categories.color AS categoryColor
        FROM tasks
        LEFT JOIN categories ON tasks.categoryId = categories.id
        WHERE tasks.deletedAt IS NULL
        ORDER BY tasks.isCompleted ASC, tasks.dueAt IS NULL, tasks.dueAt ASC,
                 tasks.priority DESC, tasks.createdAt DESC
        """,
    )
    fun observeTasks(): Flow<List<TaskWithCategory>>

    @Query(
        """
        SELECT tasks.*, categories.name AS categoryName, categories.color AS categoryColor
        FROM tasks
        LEFT JOIN categories ON tasks.categoryId = categories.id
        WHERE tasks.deletedAt IS NOT NULL
        ORDER BY tasks.deletedAt DESC
        """,
    )
    fun observeDeletedTasks(): Flow<List<TaskWithCategory>>

    @Query(
        """
        SELECT tasks.*, categories.name AS categoryName, categories.color AS categoryColor
        FROM tasks
        LEFT JOIN categories ON tasks.categoryId = categories.id
        WHERE tasks.id = :id AND tasks.deletedAt IS NULL
        """,
    )
    fun observeTask(id: Long): Flow<TaskWithCategory?>

    @Query(
        """
        SELECT tasks.*, categories.name AS categoryName, categories.color AS categoryColor
        FROM tasks
        LEFT JOIN categories ON tasks.categoryId = categories.id
        WHERE tasks.id = :id AND tasks.deletedAt IS NULL
        """,
    )
    suspend fun getTask(id: Long): TaskWithCategory?

    @Query("SELECT * FROM tasks")
    suspend fun getAllTasks(): List<TaskEntity>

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
